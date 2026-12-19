package com.voxai.local.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.voxai.local.core.io.BoundedIo
import com.voxai.local.core.io.BoundedIoException
import com.voxai.local.core.model.ArchiveEntry
import com.voxai.local.core.model.ArchiveGuard
import com.voxai.local.core.model.ImportResult as StoredResult
import com.voxai.local.core.model.ModelFiles
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.ModelPathGuard
import com.voxai.local.core.model.ModelStorage
import com.voxai.local.core.model.Sha256
import com.voxai.local.voice.FluidFiles
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

typealias ModelRow = com.voxai.local.core.model.ModelRow
typealias ModelSnapshot = com.voxai.local.core.model.ModelSnapshot

/** Copy result. [Failed.message] is safe to show. It does not include file contents. */
sealed class ImportResult {
    data class Stored(val sha256: String, val bytes: Long) : ImportResult()
    data class Failed(val message: String) : ImportResult()
}

/**
 * App-private model files under `filesDir/models`.
 *
 * Picker imports go through [import]. A downloader that already has the bytes
 * uses [commit]. Both paths check the file, rename a `.partial` onto the slot,
 * and write the `.sha256` sidecar. [verifyOrDelete] drops a stored file whose
 * sidecar no longer matches. This class does not open a connection.
 */
class ModelRepository(private val context: Context) {
    private val storage = ModelStorage(File(context.filesDir, "models"))

    /** Delete leftover `.partial` files from an interrupted import. */
    fun sweepPartials() = storage.sweepPartials()

    /**
     * Copy [uri] into the slot for [kind].
     * [expected] is optional. When set, it must be 64 hex characters and must match the bytes.
     */
    fun import(uri: Uri, kind: ModelKind, expected: String?): ImportResult {
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Exception) {
            null
        }
        return try {
            storage.importStream(kind, input, expected).toApp()
        } finally {
            try {
                input?.close()
            } catch (_: Exception) {
                // The stream is already closed, or it never opened.
            }
        }
    }

    /**
     * Install [staged] into the slot for [kind].
     *
     * [expectedSha256] is required. On success the slot file and its `.sha256`
     * sidecar are in place and [snapshot] reports the slot as trusted.
     * Call [com.voxai.local.runtime.VoxRuntime.commitModel] or
     * [com.voxai.local.runtime.VoxRuntime.refreshModels] so `publishHardware` reloads.
     */
    fun commit(kind: ModelKind, staged: File, expectedSha256: String): ImportResult {
        return storage.commit(kind, staged, expectedSha256).toApp()
    }

    /**
     * Copy [input] into the slot for [kind], then do the same checks as [commit].
     * [expectedSha256] is required. This does not close [input].
     */
    fun commit(kind: ModelKind, input: InputStream, expectedSha256: String): ImportResult {
        return storage.commit(kind, input, expectedSha256).toApp()
    }

    /** Remove the model file and its sidecar hash. */
    fun delete(kind: ModelKind) = storage.delete(kind)

    /** Recompute each sidecar hash. Delete the file when it does not match. */
    fun verifyOrDelete() = storage.verifyOrDelete()

    /** Current rows. Call after import, commit, delete, or [verifyOrDelete]. */
    fun snapshot(): ModelSnapshot = storage.snapshot()

    /** Absolute paths of the weights file and the mmproj, whether or not they exist yet. */
    fun sicoPaths(): Pair<String, String> = storage.sicoPaths()

    /**
     * Absolute paths of the four Fluid graph files.
     *
     * The external weights are not passed to sherpa. They must sit in the same
     * directory, under `encoder-model.int8.onnx.data`, `decoder.int8.onnx.data`,
     * and `joiner.int8.onnx.data`.
     */
    fun fluidPaths(): FluidFiles {
        return FluidFiles(
            encoder = storage.slotFile(ModelKind.FLUID_ENCODER).absolutePath,
            decoder = storage.slotFile(ModelKind.FLUID_DECODER).absolutePath,
            joiner = storage.slotFile(ModelKind.FLUID_JOINER).absolutePath,
            tokens = storage.slotFile(ModelKind.FLUID_TOKENS).absolutePath,
        )
    }

    /** Destination file for [kind], whether or not it exists yet. */
    fun slotFile(kind: ModelKind): File = storage.slotFile(kind)

    /** In-progress import beside [slotFile]. [sweepPartials] deletes these. */
    fun partialFile(kind: ModelKind): File = storage.partialFile(kind)

    /** Resumable download beside [slotFile]. Left in place across process death. */
    fun downloadPartFile(kind: ModelKind): File = storage.downloadPartFile(kind)

    /** Delete `.part` files after Cancel or a checksum failure. */
    fun sweepDownloadParts() = storage.sweepDownloadParts()

    /** Bytes free on the volume that holds the model directory. */
    fun availableBytes(): Long {
        val dir = File(context.filesDir, "models")
        dir.mkdirs()
        return StatFs(dir.absolutePath).availableBytes
    }

    /**
     * True when the slot already has this pinned size and sidecar digest.
     * Skips a repeat download without hashing the whole file again.
     */
    fun matchesStored(kind: ModelKind, sha256: String, bytes: Long): Boolean {
        if (kind == ModelKind.UNKNOWN || bytes <= 0L) return false
        val file = slotFile(kind)
        if (!file.isFile || file.length() != bytes) return false
        val side = File(file.parentFile, file.name + ".sha256")
        if (!side.isFile) return false
        return Sha256.matches(sha256, side.readText().trim())
    }

    /**
     * Import one picker file. The display name chooses the slot.
     * A zip is unpacked only after every entry stays inside the unpack directory.
     */
    fun importNamed(uri: Uri, displayName: String, expected: String?): ImportResult {
        val leaf = displayName.substringAfterLast('/').substringAfterLast('\\')
        if (leaf.endsWith(".zip", ignoreCase = true)) return importZip(uri)
        val kind = ModelFiles.classify(leaf)
        if (kind == ModelKind.UNKNOWN) {
            return ImportResult.Failed("Import a .gguf model, an mmproj, a Fluid ONNX file, vocab.txt, or a .onnx.data file.")
        }
        return import(uri, kind, expected)
    }

    private fun importZip(uri: Uri): ImportResult {
        val root = File(context.filesDir, "models")
        val incoming = File(root, "incoming")
        incoming.mkdirs()
        val zipFile = File(incoming, "archive.zip")
        val unpack = File(incoming, "unpack")
        if (unpack.exists()) unpack.deleteRecursively()
        unpack.mkdirs()
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                zipFile.outputStream().use { output ->
                    BoundedIo.copyCapped(input, output, ArchiveGuard.MAX_TOTAL_BYTES)
                }
            } ?: return ImportResult.Failed("That archive couldn't be read.")
            ZipFile(zipFile).use { zip ->
                val planned = zip.entries().toList().map { entry ->
                    ArchiveEntry(entry.name, entry.size, symlink = false, directory = entry.isDirectory)
                }
                if (ArchiveGuard.problem(planned, unpack) != null) {
                    return ImportResult.Failed("That archive was rejected.")
                }
                var extracted = 0L
                for (entry in zip.entries()) {
                    if (entry.isDirectory) continue
                    val relative = entry.name.replace('\\', '/')
                    val target = ModelPathGuard.resolveUnder(unpack, relative)
                        ?: return ImportResult.Failed("That archive was rejected.")
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            extracted += BoundedIo.copyCapped(
                                input,
                                output,
                                ArchiveGuard.MAX_TOTAL_BYTES - extracted,
                            )
                        }
                    }
                }
            }
            var stored = 0
            val files = unpack.walkTopDown().filter { it.isFile }.toList()
            for (file in files) {
                val kind = ModelFiles.classify(file.name)
                if (kind == ModelKind.UNKNOWN) continue
                val adopted = commit(kind, file, hashOf(file))
                if (adopted is ImportResult.Stored) stored += 1
            }
            if (stored == 0) ImportResult.Failed("No model files were found in that archive.")
            else ImportResult.Stored("", stored.toLong())
        } catch (_: BoundedIoException) {
            ImportResult.Failed("That archive was rejected.")
        } catch (_: Exception) {
            ImportResult.Failed("That archive could not be imported.")
        } finally {
            zipFile.delete()
            if (unpack.exists()) unpack.deleteRecursively()
        }
    }

    private fun hashOf(file: File): String {
        file.inputStream().use { input ->
            return Sha256.hexStreaming { buffer -> input.read(buffer) }
        }
    }

    private fun StoredResult.toApp(): ImportResult = when (this) {
        is StoredResult.Stored -> ImportResult.Stored(sha256, bytes)
        is StoredResult.Failed -> ImportResult.Failed(message)
    }
}
