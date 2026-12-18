package com.voxai.local.core.catalog

import com.voxai.local.core.vision.JsonMini
import com.voxai.local.core.vision.JsonParseException
import com.voxai.local.core.vision.JsonValue
import com.voxai.local.core.vision.uniqueMap

/** One model card from a search response. [gated] blocks one-tap download. */
data class HfModelCard(
    val repoId: String,
    val downloads: Long,
    val likes: Long,
    val pipelineTag: String,
    val tags: List<String>,
    val gated: Boolean,
)

/** One file from a model tree. [lfsOid] is the content digest when the file is LFS. */
data class HfBlob(
    val path: String,
    val size: Long,
    val lfsOid: String?,
)

/** Weights plus an optional projector. [warning] is set when vision cannot run. */
data class GguPair(
    val weights: HfBlob?,
    val projector: HfBlob?,
    val warning: String,
) {
    val visionReady: Boolean = weights != null && projector != null && warning.isEmpty()
}

/** Shown when a repository requires a terms click on the model site. */
const val GATED_MESSAGE = "Requires accepting terms on Hugging Face"

/** Shown when a GGUF has no projector. Vision stays off. */
const val TEXT_ONLY_WARNING = "Text-only GGUF: no vision projector; VoxAI vision requires an mmproj"

/** Query string for the model search. The caller adds the allowed host. */
fun hfSearchQuery(rawQuery: String): String {
    val q = rawQuery.trim().take(120)
    return listOf(
        "filter=gguf",
        "search=${encodeQuery(q)}",
        "sort=downloads",
        "direction=-1",
        "limit=20",
        "expand%5B%5D=gated",
        "expand%5B%5D=downloads",
        "expand%5B%5D=likes",
        "expand%5B%5D=pipeline_tag",
        "expand%5B%5D=tags",
    ).joinToString("&")
}

/** Path of the recursive tree request. [revision] is a branch or commit, not a URL. */
fun hfTreePath(repoId: String, revision: String): String? {
    if (!REPO_ID.matches(repoId)) return null
    if (!REVISION.matches(revision)) return null
    return "/api/models/$repoId/tree/$revision?recursive=true"
}

/** Resolve path for one object. Null when the repo, revision, or file name is unsafe. */
fun hfResolvePath(repoId: String, revision: String, fileName: String): String? {
    if (!REPO_ID.matches(repoId) || !REVISION.matches(revision)) return null
    if (fileName.contains("..") || fileName.any { it == '/' || it == '\\' || it == '\u0000' }) return null
    if (!FILE_NAME.matches(fileName)) return null
    return "/$repoId/resolve/$revision/${encodePathSegment(fileName)}"
}

object GgufSelection {
    fun isProjector(name: String): Boolean {
        val lower = baseName(name)
        return lower.endsWith(".gguf") && "mmproj" in lower && !isSplit(lower)
    }

    fun isWeight(name: String): Boolean {
        val lower = baseName(name)
        return lower.endsWith(".gguf") && "mmproj" !in lower && "imatrix" !in lower && !isSplit(lower)
    }

    fun chooseWeight(names: List<String>): String? {
        val candidates = names.filter { isWeight(it) }
        if (candidates.isEmpty()) return null
        return candidates.minWith(compareBy({ weightRank(it) }, { it.lowercase() }))
    }

    fun chooseProjector(names: List<String>): String? {
        val candidates = names.filter { isProjector(it) }
        if (candidates.isEmpty()) return null
        return candidates.minWith(compareBy({ projectorRank(it) }, { it.lowercase() }))
    }

    fun pair(files: List<HfBlob>): GguPair {
        val byName = files.associateBy { baseName(it.path) }
        val weightName = chooseWeight(files.map { it.path })
        val projectorName = chooseProjector(files.map { it.path })
        val weights = weightName?.let { name -> files.firstOrNull { baseName(it.path) == baseName(name) } }
            ?: weightName?.let { byName[baseName(it)] }
        val projector = projectorName?.let { name -> files.firstOrNull { baseName(it.path) == baseName(name) } }
        val warning = if (weights != null && projector == null) TEXT_ONLY_WARNING else ""
        return GguPair(weights, projector, warning)
    }

    fun quantizationLabel(fileName: String): String {
        val leaf = fileName.substringAfterLast('/').substringAfterLast('\\')
        val match = QUANT.find(leaf) ?: return "gguf"
        return match.value
    }

    private fun weightRank(name: String): Int {
        val lower = name.lowercase()
        return when {
            "q4_k_m" in lower -> 0
            "q5_k_m" in lower -> 1
            "q8_0" in lower -> 2
            else -> 3
        }
    }

    private fun projectorRank(name: String): Int {
        val lower = name.lowercase()
        return when {
            "f16" in lower && "bf16" !in lower -> 0
            "bf16" in lower -> 1
            "q8_0" in lower -> 2
            else -> 3
        }
    }

    private fun isSplit(name: String): Boolean = SPLIT.containsMatchIn(name)

    private fun baseName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\').lowercase()

    private val SPLIT = Regex("-\\d{5}-of-\\d{5}")
    private val QUANT = Regex("""(?i)(IQ\d+_[A-Z0-9]+|Q\d+_K_[A-Z0-9]+|Q\d+_K|Q\d+_\d+|BF16|F16|F32|INT8)""")
}

object HfIndexParser {
    fun search(json: String): List<HfModelCard> {
        val root = parse(json) as? JsonValue.Arr ?: return emptyList()
        return root.items.mapNotNull { item ->
            val obj = item as? JsonValue.Obj ?: return@mapNotNull null
            val map = try {
                obj.uniqueMap()
            } catch (_: JsonParseException) {
                return@mapNotNull null
            }
            val id = (map["id"] as? JsonValue.Str)?.value ?: (map["modelId"] as? JsonValue.Str)?.value
            if (id.isNullOrBlank() || !REPO_ID.matches(id)) return@mapNotNull null
            HfModelCard(
                repoId = id,
                downloads = longValue(map["downloads"]),
                likes = longValue(map["likes"]),
                pipelineTag = (map["pipeline_tag"] as? JsonValue.Str)?.value.orEmpty(),
                tags = strings(map["tags"]),
                gated = blocksDownload(map["gated"]),
            )
        }
    }

    fun tree(json: String): List<HfBlob> {
        val root = parse(json) as? JsonValue.Arr ?: return emptyList()
        return root.items.mapNotNull { item ->
            val obj = item as? JsonValue.Obj ?: return@mapNotNull null
            val map = try {
                obj.uniqueMap()
            } catch (_: JsonParseException) {
                return@mapNotNull null
            }
            val type = (map["type"] as? JsonValue.Str)?.value ?: "file"
            if (type != "file") return@mapNotNull null
            val path = (map["path"] as? JsonValue.Str)?.value ?: (map["rfilename"] as? JsonValue.Str)?.value
            if (path.isNullOrBlank()) return@mapNotNull null
            val lfs = map["lfs"] as? JsonValue.Obj
            val lfsMap = try {
                lfs?.uniqueMap()
            } catch (_: JsonParseException) {
                null
            }
            val oid = (lfsMap?.get("oid") as? JsonValue.Str)?.value
            val size = longValue(lfsMap?.get("size")).takeIf { it > 0 } ?: longValue(map["size"])
            HfBlob(path = path, size = size, lfsOid = oid?.takeIf { it.length == 64 })
        }
    }

    fun blocksDownload(value: JsonValue?): Boolean = when (value) {
        null, JsonValue.Null -> false
        is JsonValue.Bool -> value.value
        is JsonValue.Str -> !value.value.equals("false", ignoreCase = true)
        else -> true
    }

    private fun parse(json: String): JsonValue = try {
        JsonMini.parse(json)
    } catch (_: JsonParseException) {
        JsonValue.Arr(emptyList())
    }

    private fun longValue(value: JsonValue?): Long = when (value) {
        is JsonValue.Num -> value.raw.toLongOrNull() ?: value.raw.toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }

    private fun strings(value: JsonValue?): List<String> {
        val array = value as? JsonValue.Arr ?: return emptyList()
        return array.items.mapNotNull { (it as? JsonValue.Str)?.value }
    }
}

private val REPO_ID = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
private val REVISION = Regex("^[A-Za-z0-9._-]{1,64}$")
private val FILE_NAME = Regex("^[A-Za-z0-9._-]{1,180}$")

private fun encodeQuery(raw: String): String = buildString {
    for (char in raw) {
        when {
            char.isLetterOrDigit() || char in "-_.~" -> append(char)
            else -> append("%" + char.code.toString(16).uppercase().padStart(2, '0'))
        }
    }
}

private fun encodePathSegment(raw: String): String = encodeQuery(raw)
