package com.voxai.local.data

import android.content.Context
import android.net.Uri
import com.voxai.local.core.model.FluidSet
import com.voxai.local.core.model.GgufHeader
import com.voxai.local.core.model.ModelKind
import com.voxai.local.core.model.Sha256
import com.voxai.local.core.model.SicoSet
import java.io.File
import java.io.FileInputStream

/** One row on the Local models screen. [trusted] means the sidecar SHA-256 matched the bytes. */
data class ModelRow(
    val kind: ModelKind,
    val title: String,
    val present: Boolean,
    val bytes: Long,
    val sha256: String,
    val trusted: Boolean,
)

/** Point-in-time view of the Sico and Fluid sets plus the six UI rows. */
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
 * Copies model files into `filesDir/models` and checks them.
 *
 * The copy lands in a `.partial` file first. A bad GGUF header, a tiny file,
 * or an optional SHA-256 mismatch deletes that partial and keeps the previous
 * file. [verifyOrDelete] drops a stored file whose sidecar hash no longer matches.
 */
class ModelRepository(private val context: Context) {
    private val root = File(context.filesDir, "models")
    private val trusted = mutableSetOf<ModelKind>()
    private val lock = Any()

    /** Delete leftover `.partial` files from an interrupted import. */
    fun sweepPartials() {
        if (!root.exists()) return
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".partial") }.forEach { it.delete() }
    }

    /**
     * Copy [uri] into the slot for [kind].
     * [expected] is optional. When set, it must be 64 hex characters and must match the bytes.
     */
    fun import(uri: Uri, kind: ModelKind, expected: String?): ImportResult {
        if (kind == ModelKind.UNKNOWN) return ImportResult.Failed("Choose a model slot first.")
        val cleanExpected = expected?.trim()?.lowercase().orEmpty()
        if (cleanExpected.isNotEmpty() && !Sha256.matches(cleanExpected, cleanExpected)) {
            return ImportResult.Failed("SHA-256 must be 64 hex characters.")
        }
        val dest = fileFor(kind)
        dest.parentFile?.mkdirs()
        val partial = File(dest.parentFile, dest.name + ".partial")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                partial.outputStream().use { output -> input.copyTo(output) }
            } ?: return ImportResult.Failed("That file couldn't be read.")
            if (kind == ModelKind.SICO_GGUF || kind == ModelKind.SICO_MMPROJ) {
                val header = ByteArray(8)
                val count = partial.inputStream().use { it.read(header) }
                if (count < 8 || !GgufHeader.isValid(header)) {
                    partial.delete()
                    return ImportResult.Failed("That file is not a GGUF model.")
                }
            } else if (partial.length() < 32L) {
                partial.delete()
                return ImportResult.Failed("That file looks empty.")
            }
            val actual = hashFile(partial)
            if (cleanExpected.isNotEmpty() && !Sha256.matches(cleanExpected, actual)) {
                partial.delete()
                return ImportResult.Failed("SHA-256 does not match the file.")
            }
            if (dest.exists() && !dest.delete()) {
                partial.delete()
                return ImportResult.Failed("Couldn't replace the previous file.")
            }
            if (!partial.renameTo(dest)) {
                partial.copyTo(dest, overwrite = true)
                partial.delete()
            }
            sidecar(kind).writeText(actual)
            synchronized(lock) { trusted += kind }
            ImportResult.Stored(actual, dest.length())
        } catch (_: Exception) {
            partial.delete()
            ImportResult.Failed("Import failed.")
        }
    }

    /** Remove the model file and its sidecar hash. */
    fun delete(kind: ModelKind) {
        fileFor(kind).delete()
        sidecar(kind).delete()
        synchronized(lock) { trusted -= kind }
    }

    /** Recompute each sidecar hash. Delete the file when it does not match. */
    fun verifyOrDelete() {
        synchronized(lock) { trusted.clear() }
        storedKinds().forEach { kind ->
            val file = fileFor(kind)
            val side = sidecar(kind)
            if (!file.exists()) {
                side.delete()
                return@forEach
            }
            val expected = if (side.exists()) side.readText().trim() else ""
            val actual = hashFile(file)
            if (Sha256.matches(expected, actual)) {
                synchronized(lock) { trusted += kind }
            } else {
                file.delete()
                side.delete()
            }
        }
    }

    /** Current rows. Call after import, delete, or [verifyOrDelete]. */
    fun snapshot(): ModelSnapshot {
        val rows = listOf(
            row(ModelKind.SICO_GGUF, "Sico-GUI weights"),
            row(ModelKind.SICO_MMPROJ, "Sico-GUI mmproj"),
            row(ModelKind.FLUID_ENCODER, "Fluid encoder"),
            row(ModelKind.FLUID_DECODER, "Fluid decoder"),
            row(ModelKind.FLUID_JOINER, "Fluid joiner"),
            row(ModelKind.FLUID_TOKENS, "Fluid tokens"),
        )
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
            ),
            rows = rows,
        )
    }

    private fun row(kind: ModelKind, title: String): ModelRow {
        val file = fileFor(kind)
        val side = sidecar(kind)
        val present = file.exists() && file.length() > 0L
        val sha = if (present && side.exists()) side.readText().trim() else ""
        val trustedKind = synchronized(lock) { kind in trusted }
        return ModelRow(kind, title, present, if (present) file.length() else 0L, sha, trustedKind && present)
    }

    /** Absolute paths of the weights file and the mmproj, whether or not they exist yet. */
    fun sicoPaths(): Pair<String, String> {
        return fileFor(ModelKind.SICO_GGUF).absolutePath to fileFor(ModelKind.SICO_MMPROJ).absolutePath
    }

    /** Absolute paths of the four Fluid files. */
    fun fluidPaths(): com.voxai.local.voice.FluidFiles {
        return com.voxai.local.voice.FluidFiles(
            encoder = fileFor(ModelKind.FLUID_ENCODER).absolutePath,
            decoder = fileFor(ModelKind.FLUID_DECODER).absolutePath,
            joiner = fileFor(ModelKind.FLUID_JOINER).absolutePath,
            tokens = fileFor(ModelKind.FLUID_TOKENS).absolutePath,
        )
    }

    private fun fileFor(kind: ModelKind): File = when (kind) {
        ModelKind.SICO_GGUF -> File(root, "sico-gui.gguf")
        ModelKind.SICO_MMPROJ -> File(root, "sico-gui.mmproj")
        ModelKind.FLUID_ENCODER -> File(root, "fluid/encoder.onnx")
        ModelKind.FLUID_DECODER -> File(root, "fluid/decoder.onnx")
        ModelKind.FLUID_JOINER -> File(root, "fluid/joiner.onnx")
        ModelKind.FLUID_TOKENS -> File(root, "fluid/tokens.txt")
        ModelKind.UNKNOWN -> File(root, "unused.bin")
    }

    private fun sidecar(kind: ModelKind): File {
        val file = fileFor(kind)
        return File(file.parentFile, file.name + ".sha256")
    }

    private fun storedKinds(): List<ModelKind> = ModelKind.entries.filter { it != ModelKind.UNKNOWN }

    private fun hashFile(file: File): String {
        FileInputStream(file).use { input ->
            return Sha256.hexStreaming { buffer -> input.read(buffer) }
        }
    }
}
