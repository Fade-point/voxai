package com.voxai.local.data

import android.content.Context
import android.net.Uri
import com.voxai.local.core.model.ImportResult as StoredResult
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.ModelStorage
import com.voxai.local.voice.FluidFiles
import java.io.File
import java.io.InputStream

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

    /** In-progress download beside [slotFile]. [sweepPartials] deletes these. */
    fun partialFile(kind: ModelKind): File = storage.partialFile(kind)

    private fun StoredResult.toApp(): ImportResult = when (this) {
        is StoredResult.Stored -> ImportResult.Stored(sha256, bytes)
        is StoredResult.Failed -> ImportResult.Failed(message)
    }
}
