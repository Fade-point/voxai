package com.voxai.local.net

import android.content.Context
import com.voxai.local.core.catalog.GgufSelection
import com.voxai.local.core.catalog.HfBlob
import com.voxai.local.core.catalog.HfIndexParser
import com.voxai.local.core.catalog.HfModelCard
import com.voxai.local.core.catalog.TEXT_ONLY_WARNING
import com.voxai.local.core.catalog.hfSearchQuery
import com.voxai.local.core.catalog.hfTreePath
import com.voxai.local.core.model.CatalogArtifact
import com.voxai.local.core.model.DefaultModelCatalog
import com.voxai.local.core.model.DownloadVerifier
import com.voxai.local.core.model.HashDecision
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.StoragePlan
import com.voxai.local.data.ImportResult
import com.voxai.local.data.ModelRepository
import java.util.concurrent.atomic.AtomicBoolean

/** Progress for one file inside a user-started download. */
data class TransferTick(
    val label: String,
    val fileIndex: Int,
    val fileCount: Int,
    val bytesRead: Long,
    val bytesTotal: Long,
)

/**
 * User-started model downloads.
 *
 * Nothing here runs unless a screen calls it. Files land in the repository
 * only after the size and SHA-256 match. A cancel deletes the `.part` file.
 * A transient drop leaves `.part` so the next tap can resume with Range.
 */
class ModelDownloadRepository(
    context: Context,
    private val models: ModelRepository,
) {
    private val http = HfHttpClient()
    private val network = NetworkStatus(context)
    private val cancel = AtomicBoolean(false)
    private val pause = AtomicBoolean(false)

    fun cancel() {
        cancel.set(true)
    }

    /** Stop the transfer and keep `.part` files so the next tap can resume. */
    fun pause() {
        pause.set(true)
    }

    private fun stopped(): Boolean = cancel.get() || pause.get()

    fun search(query: String): List<HfModelCard> {
        cancel.set(false)
        pause.set(false)
        val text = http.getText(endpoint("/api/models?${hfSearchQuery(query)}")) { stopped() }
        return HfIndexParser.search(text)
    }

    /** Null when the bundle is stored. Otherwise a short message safe to show. */
    fun installRecommended(onProgress: (TransferTick) -> Unit): String? {
        cancel.set(false)
        pause.set(false)
        val offline = offlineMessage()
        if (offline != null) return offline
        val files = DefaultModelCatalog.artifacts
        val needed = files.sumOf { file ->
            if (models.matchesStored(file.kind, file.sha256, file.bytes)) 0L else file.bytes
        }
        if (!StoragePlan.fits(models.availableBytes(), needed)) {
            return "Not enough free space. The bundle needs about 4.21 GB plus a little extra."
        }
        files.forEachIndexed { index, file ->
            if (cancel.get()) {
                models.sweepDownloadParts()
                return "Download cancelled."
            }
            if (pause.get()) {
                return "Download paused. Tap install to resume."
            }
            if (models.matchesStored(file.kind, file.sha256, file.bytes)) {
                onProgress(TransferTick(file.fileName, index, files.size, file.bytes, file.bytes))
                return@forEachIndexed
            }
            val failure = fetchPinned(file, index, files.size, onProgress)
            if (failure != null) return failure
        }
        return null
    }

    /**
     * Download the best GGUF pair from [repoId] at revision `main`.
     * Returns a warning when the weights are text-only, or an error message.
     */
    fun installAlternative(repoId: String, onProgress: (TransferTick) -> Unit): InstallOutcome {
        cancel.set(false)
        pause.set(false)
        val offline = offlineMessage()
        if (offline != null) return InstallOutcome.Failed(offline)
        val tree = hfTreePath(repoId, "main") ?: return InstallOutcome.Failed("That repository name is not allowed.")
        val blobs = HfIndexParser.tree(http.getText(endpoint(tree)) { stopped() })
        val pair = GgufSelection.pair(blobs)
        val weights = pair.weights ?: return InstallOutcome.Failed("No compatible GGUF weights in that repository.")
        if (weights.path.contains('/')) return InstallOutcome.Failed("That weights file is not a single file name.")
        val files = mutableListOf(weights to ModelKind.SICO_GGUF)
        pair.projector?.let { projector ->
            if (!projector.path.contains('/')) files += projector to ModelKind.SICO_MMPROJ
        }
        val needed = files.sumOf { it.first.size }
        if (!StoragePlan.fits(models.availableBytes(), needed)) {
            return InstallOutcome.Failed("Not enough free space for that model.")
        }
        files.forEachIndexed { index, (blob, kind) ->
            if (cancel.get()) {
                models.sweepDownloadParts()
                return InstallOutcome.Failed("Download cancelled.")
            }
            if (pause.get()) {
                return InstallOutcome.Failed("Download paused. Tap install to resume.")
            }
            val failure = fetchBlob(repoId, "main", blob, kind, index, files.size, onProgress)
            if (failure != null) return InstallOutcome.Failed(failure)
        }
        return if (pair.projector == null) InstallOutcome.Stored(TEXT_ONLY_WARNING) else InstallOutcome.Stored("")
    }

    private fun fetchPinned(file: CatalogArtifact, index: Int, count: Int, onProgress: (TransferTick) -> Unit): String? {
        return fetch(
            url = file.resolveUrl,
            kind = file.kind,
            label = file.fileName,
            expectedBytes = file.bytes,
            pinned = file.sha256,
            index = index,
            count = count,
            onProgress = onProgress,
        )
    }

    private fun fetchBlob(
        repoId: String,
        revision: String,
        blob: HfBlob,
        kind: ModelKind,
        index: Int,
        count: Int,
        onProgress: (TransferTick) -> Unit,
    ): String? {
        val name = blob.path.substringAfterLast('/')
        val oid = DownloadVerifier.normalizeEtag(blob.lfsOid)
        if (oid.isEmpty()) return "That file has no content hash yet."
        return fetch(DefaultModelCatalog.resolveUrl(repoId, revision, name), kind, name, blob.size, oid, index, count, onProgress)
    }

    private fun fetch(
        url: String,
        kind: ModelKind,
        label: String,
        expectedBytes: Long,
        pinned: String,
        index: Int,
        count: Int,
        onProgress: (TransferTick) -> Unit,
    ): String? {
        val partial = models.downloadPartFile(kind)
        return try {
            val downloaded = http.download(url, partial, expectedBytes, { stopped() }) { read ->
                onProgress(TransferTick(label, index, count, read, expectedBytes))
            }
            if (expectedBytes > 0L && downloaded.bytes != expectedBytes) {
                partial.delete()
                return "The file size does not match."
            }
            val etag = DownloadVerifier.normalizeEtag(downloaded.linkedEtag)
            if (etag.isNotEmpty() && !etag.equals(pinned, ignoreCase = true)) {
                partial.delete()
                return "The download checksum did not match."
            }
            if (DownloadVerifier.decide(pinned, downloaded.linkedEtag, downloaded.sha256) is HashDecision.Mismatch) {
                partial.delete()
                return "SHA-256 does not match the file."
            }
            when (val stored = models.commit(kind, partial, pinned)) {
                is ImportResult.Failed -> {
                    partial.delete()
                    stored.message
                }
                is ImportResult.Stored -> {
                    onProgress(TransferTick(label, index, count, stored.bytes, expectedBytes.coerceAtLeast(stored.bytes)))
                    null
                }
            }
        } catch (error: Exception) {
            if (cancel.get()) {
                partial.delete()
                models.sweepDownloadParts()
                "Download cancelled."
            } else {
                "Download paused. Tap install to resume."
            }
        }
    }

    private fun offlineMessage(): String? {
        return if (network.online()) null else "Connect to a network to download models."
    }

    private fun endpoint(pathAndQuery: String): String = DefaultModelCatalog.HUGGING_FACE_HOST + pathAndQuery
}

/** Result of an alternative-model download. [warning] is empty when a projector was stored too. */
sealed class InstallOutcome {
    data class Stored(val warning: String) : InstallOutcome()
    data class Failed(val message: String) : InstallOutcome()
}
