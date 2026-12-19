package com.voxai.local.core.model

import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/** One row on the Local models screen. [trusted] means the sidecar SHA-256 matched the bytes. */
data class ModelRow(
    val kind: ModelKind,
    val title: String,
    val present: Boolean,
    val bytes: Long,
    val sha256: String,
    val trusted: Boolean,
)

/** Point-in-time view of the Sico and Fluid sets plus the model rows. */
data class ModelSnapshot(
    val sico: SicoSet,
    val fluid: FluidSet,
    val rows: List<ModelRow>,
)

/** Copy result. [Failed.message] is safe to show. It does not include file contents. */
sealed class ImportResult {
    data class Stored(val sha256: String, val bytes: Long) : ImportResult()
    data class Failed(val message: String) : ImportResult()
}

/**
 * Copies model files into [root] and checks them.
 *
 * The copy lands in a `.partial` file first. A bad GGUF header, a tiny file,
 * or a SHA-256 mismatch deletes that partial and keeps the previous file.
 * [verifyOrDelete] drops a stored file whose sidecar hash no longer matches.
 *
 * Fluid weight files are stored under the exact names the ONNX graphs reference.
 */
class ModelStorage(private val root: File) {
    private val trusted = mutableSetOf<ModelKind>()
    private val ioLock = Any()
    private val trustedLock = Any()

    /** Delete leftover `.partial` files and restore a slot left mid-rename. */
    fun sweepPartials() {
        synchronized(ioLock) {
            if (!root.exists()) return
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(PARTIAL) }
                .toList()
                .forEach { it.delete() }
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(REPLACING) && !it.name.endsWith(SIDE_REPLACING) }
                .toList()
                .forEach { recoverReplacing(it) }
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(SIDE_REPLACING) }
                .toList()
                .forEach { sideBackup ->
                    val side = File(sideBackup.parentFile, sideBackup.name.removeSuffix(REPLACING))
                    if (!side.exists()) sideBackup.renameTo(side) else sideBackup.delete()
                }
        }
    }

    /** Destination file for [kind], whether or not it exists yet. */
    fun slotFile(kind: ModelKind): File = File(root, ModelSlots.relativePath(kind))

    /** In-progress file beside [slotFile]. [sweepPartials] deletes these. */
    fun partialFile(kind: ModelKind): File {
        val dest = slotFile(kind)
        return File(dest.parentFile, dest.name + PARTIAL)
    }

    /**
     * Resumable download file beside [slotFile].
     * [sweepPartials] leaves these so a dropped transfer can send Range.
     */
    fun downloadPartFile(kind: ModelKind): File {
        val dest = slotFile(kind)
        return File(dest.parentFile, dest.name + DownloadResume.PART_SUFFIX)
    }

    /** Delete `.part` files after an explicit cancel or a hash failure. */
    fun sweepDownloadParts() {
        synchronized(ioLock) {
            if (!root.exists()) return
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(DownloadResume.PART_SUFFIX) }
                .toList()
                .forEach { it.delete() }
        }
    }

    /**
     * Copy [input] into the slot for [kind].
     * [expectedSha256] is optional. When set, it must be 64 hex characters and must match.
     * A null stream fails without creating a file. This does not close [input].
     */
    fun importStream(kind: ModelKind, input: InputStream?, expectedSha256: String?): ImportResult {
        if (kind == ModelKind.UNKNOWN) return ImportResult.Failed("Choose a model slot first.")
        val clean = expectedSha256?.trim().orEmpty()
        if (clean.isNotEmpty() && !Sha256.matches(clean, clean)) {
            return ImportResult.Failed("SHA-256 must be 64 hex characters.")
        }
        if (input == null) return ImportResult.Failed("That file couldn't be read.")
        return synchronized(ioLock) {
            val partial = partialFile(kind)
            partial.parentFile?.mkdirs()
            try {
                partial.outputStream().use { output -> input.copyTo(output) }
                accept(kind, partial, clean.ifEmpty { null }, "Import failed.")
            } catch (_: Exception) {
                partial.delete()
                ImportResult.Failed("Import failed.")
            }
        }
    }

    /**
     * Install [staged] into the slot for [kind].
     *
     * [staged] is a finished download, usually the slot's `.partial` file.
     * [expectedSha256] is required. The file is checked, then renamed onto the slot,
     * and the lowercase digest is written to the `.sha256` sidecar.
     * A mismatch deletes [staged] and leaves the previous slot file in place.
     * A bad hash string does not delete [staged].
     */
    fun commit(kind: ModelKind, staged: File, expectedSha256: String): ImportResult {
        if (kind == ModelKind.UNKNOWN) return ImportResult.Failed("Choose a model slot first.")
        val clean = expectedSha256.trim()
        if (!Sha256.matches(clean, clean)) {
            return ImportResult.Failed("SHA-256 must be 64 hex characters.")
        }
        if (!staged.isFile) return ImportResult.Failed("That file couldn't be read.")
        return synchronized(ioLock) {
            val partial = stagePartial(kind, staged) ?: return ImportResult.Failed("Couldn't store the file.")
            accept(kind, partial, clean, "Couldn't store the file.")
        }
    }

    /**
     * Copy [input] into the slot partial, then [commit].
     * [expectedSha256] is required. This does not close [input].
     */
    fun commit(kind: ModelKind, input: InputStream, expectedSha256: String): ImportResult {
        if (kind == ModelKind.UNKNOWN) return ImportResult.Failed("Choose a model slot first.")
        val clean = expectedSha256.trim()
        if (!Sha256.matches(clean, clean)) {
            return ImportResult.Failed("SHA-256 must be 64 hex characters.")
        }
        return synchronized(ioLock) {
            val partial = partialFile(kind)
            partial.parentFile?.mkdirs()
            try {
                partial.outputStream().use { output -> input.copyTo(output) }
                accept(kind, partial, clean, "Couldn't store the file.")
            } catch (_: Exception) {
                partial.delete()
                ImportResult.Failed("Couldn't store the file.")
            }
        }
    }

    /** Remove the model file and its sidecar hash. */
    fun delete(kind: ModelKind) {
        synchronized(ioLock) {
            slotFile(kind).delete()
            sidecar(kind).delete()
            synchronized(trustedLock) { trusted -= kind }
        }
    }

    /** Recompute each sidecar hash. Delete the file when it does not match. */
    fun verifyOrDelete() {
        synchronized(ioLock) {
            synchronized(trustedLock) { trusted.clear() }
            ModelSlots.ordered.forEach { kind ->
                val file = slotFile(kind)
                val side = sidecar(kind)
                if (!file.exists()) {
                    side.delete()
                    return@forEach
                }
                val expected = if (side.exists()) side.readText().trim() else ""
                val actual = try {
                    hashFile(file)
                } catch (_: Exception) {
                    file.delete()
                    side.delete()
                    return@forEach
                }
                if (Sha256.matches(expected, actual)) {
                    synchronized(trustedLock) { trusted += kind }
                } else {
                    file.delete()
                    side.delete()
                }
            }
        }
    }

    /** Current rows. Call after import, delete, or [verifyOrDelete]. */
    fun snapshot(): ModelSnapshot {
        val rows = ModelSlots.ordered.map { kind -> row(kind) }
        val byKind = rows.associateBy { it.kind }
        return ModelSnapshot(
            sico = SicoSet(
                weights = byKind.getValue(ModelKind.SICO_GGUF).present,
                mmproj = byKind.getValue(ModelKind.SICO_MMPROJ).present,
                weightsHashOk = byKind.getValue(ModelKind.SICO_GGUF).trusted,
                mmprojHashOk = byKind.getValue(ModelKind.SICO_MMPROJ).trusted,
            ),
            fluid = FluidSet(
                encoder = byKind.getValue(ModelKind.FLUID_ENCODER).trusted,
                decoder = byKind.getValue(ModelKind.FLUID_DECODER).trusted,
                joiner = byKind.getValue(ModelKind.FLUID_JOINER).trusted,
                tokens = byKind.getValue(ModelKind.FLUID_TOKENS).trusted,
                encoderData = byKind.getValue(ModelKind.FLUID_ENCODER_DATA).trusted,
                decoderData = byKind.getValue(ModelKind.FLUID_DECODER_DATA).trusted,
                joinerData = byKind.getValue(ModelKind.FLUID_JOINER_DATA).trusted,
            ),
            rows = rows,
        )
    }

    /** Absolute paths of the weights file and the mmproj, whether or not they exist yet. */
    fun sicoPaths(): Pair<String, String> {
        return slotFile(ModelKind.SICO_GGUF).absolutePath to slotFile(ModelKind.SICO_MMPROJ).absolutePath
    }

    private fun row(kind: ModelKind): ModelRow {
        val file = slotFile(kind)
        val side = sidecar(kind)
        val present = file.exists() && file.length() > 0L
        val sha = if (present && side.exists()) side.readText().trim() else ""
        val trustedKind = synchronized(trustedLock) { kind in trusted }
        return ModelRow(
            kind = kind,
            title = ModelSlots.title(kind),
            present = present,
            bytes = if (present) file.length() else 0L,
            sha256 = sha,
            trusted = trustedKind && present,
        )
    }

    private fun stagePartial(kind: ModelKind, staged: File): File? {
        val partial = partialFile(kind)
        val slot = slotFile(kind)
        if (sameFile(staged, slot)) return null
        if (sameFile(staged, partial)) return partial
        val downloadPart = File(slot.parentFile, slot.name + DownloadResume.PART_SUFFIX)
        if (sameFile(staged, downloadPart)) {
            partial.parentFile?.mkdirs()
            if (partial.exists() && !partial.delete()) return null
            return try {
                if (!staged.renameTo(partial)) {
                    staged.copyTo(partial, overwrite = true)
                    staged.delete()
                }
                partial
            } catch (_: Exception) {
                partial.delete()
                null
            }
        }
        partial.parentFile?.mkdirs()
        if (partial.exists() && !partial.delete()) return null
        return try {
            if (!staged.renameTo(partial)) {
                staged.copyTo(partial, overwrite = true)
                staged.delete()
            }
            partial
        } catch (_: Exception) {
            partial.delete()
            null
        }
    }

    private fun accept(kind: ModelKind, partial: File, expected: String?, failureMessage: String): ImportResult {
        try {
            if (checksGguf(kind)) {
                val header = ByteArray(8)
                val count = partial.inputStream().use { it.read(header) }
                if (count < 8 || !GgufHeader.isValid(header)) {
                    partial.delete()
                    return ImportResult.Failed("That file is not a GGUF model.")
                }
            } else if (partial.length() < MIN_BYTES) {
                partial.delete()
                return ImportResult.Failed("That file looks empty.")
            }
            val actual = hashFile(partial)
            if (expected != null && !Sha256.matches(expected, actual)) {
                partial.delete()
                return ImportResult.Failed("SHA-256 does not match the file.")
            }
            return promote(kind, partial, actual, failureMessage)
        } catch (_: Exception) {
            partial.delete()
            return ImportResult.Failed(failureMessage)
        }
    }

    private fun promote(kind: ModelKind, partial: File, actual: String, failureMessage: String): ImportResult {
        val dest = slotFile(kind)
        val side = sidecar(kind)
        val backup = File(dest.parentFile, dest.name + REPLACING)
        val sideBackup = File(dest.parentFile, dest.name + SIDE_REPLACING)
        dest.parentFile?.mkdirs()
        if (backup.exists() || sideBackup.exists()) recoverReplacing(backup)
        val hadDest = dest.exists()
        if (hadDest && !dest.renameTo(backup)) {
            partial.delete()
            return ImportResult.Failed("Couldn't replace the previous file.")
        }
        if (side.exists() && !side.renameTo(sideBackup)) {
            if (hadDest) backup.renameTo(dest)
            partial.delete()
            return ImportResult.Failed("Couldn't replace the previous file.")
        }
        if (!partial.renameTo(dest)) {
            val copied = try {
                partial.copyTo(dest, overwrite = true)
                partial.delete()
                true
            } catch (_: Exception) {
                false
            }
            if (!copied) {
                restore(dest, side, backup, sideBackup, hadDest)
                partial.delete()
                return ImportResult.Failed(failureMessage)
            }
        }
        return try {
            side.writeText(actual)
            backup.delete()
            sideBackup.delete()
            synchronized(trustedLock) { trusted += kind }
            ImportResult.Stored(actual, dest.length())
        } catch (_: Exception) {
            dest.delete()
            side.delete()
            restore(dest, side, backup, sideBackup, hadDest)
            ImportResult.Failed(failureMessage)
        }
    }

    private fun recoverReplacing(backup: File) {
        val dest = File(backup.parentFile, backup.name.removeSuffix(REPLACING))
        val side = File(dest.parentFile, dest.name + ".sha256")
        val sideBackup = File(dest.parentFile, dest.name + SIDE_REPLACING)
        if (!dest.exists()) {
            if (backup.exists()) backup.renameTo(dest)
            if (!side.exists() && sideBackup.exists()) sideBackup.renameTo(side)
            return
        }
        if (sidecarMatches(dest, side)) {
            backup.delete()
            sideBackup.delete()
            return
        }
        dest.delete()
        side.delete()
        if (backup.exists()) backup.renameTo(dest)
        if (sideBackup.exists()) sideBackup.renameTo(side)
    }

    private fun restore(dest: File, side: File, backup: File, sideBackup: File, hadDest: Boolean) {
        if (dest.exists()) dest.delete()
        if (side.exists()) side.delete()
        if (hadDest && backup.exists()) backup.renameTo(dest)
        if (sideBackup.exists()) sideBackup.renameTo(side)
    }

    private fun sidecarMatches(file: File, side: File): Boolean {
        if (!file.isFile || !side.isFile) return false
        val expected = side.readText().trim()
        val actual = try {
            hashFile(file)
        } catch (_: Exception) {
            return false
        }
        return Sha256.matches(expected, actual)
    }

    private fun sidecar(kind: ModelKind): File {
        val file = slotFile(kind)
        return File(file.parentFile, file.name + ".sha256")
    }

    private fun hashFile(file: File): String {
        FileInputStream(file).use { input ->
            return Sha256.hexStreaming { buffer -> input.read(buffer) }
        }
    }

    private fun checksGguf(kind: ModelKind): Boolean {
        return kind == ModelKind.SICO_GGUF || kind == ModelKind.SICO_MMPROJ
    }

    private fun sameFile(left: File, right: File): Boolean {
        return left.absoluteFile.normalize() == right.absoluteFile.normalize()
    }

    companion object {
        /** Smallest non-GGUF payload that is kept. GGUF slots use the header check instead. */
        const val MIN_BYTES: Long = 32L
        private const val PARTIAL = ".partial"
        private const val REPLACING = ".replacing"
        private const val SIDE_REPLACING = ".sha256.replacing"
    }
}
