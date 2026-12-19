package com.voxai.local.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import com.voxai.local.util.SafeLog
import java.io.FileOutputStream

/**
 * App-owned 16 kHz mono PCM pipe for [android.speech.RecognizerIntent.EXTRA_AUDIO_SOURCE].
 *
 * When the recognition service reads this pipe it does not open the device
 * microphone itself, so the system start/stop earcon is not played. Stop
 * calls [AudioRecord.stop] before joining the pump thread.
 */
class RecognizerMicSource {
    private var readSide: ParcelFileDescriptor? = null
    private var writeSide: ParcelFileDescriptor? = null
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    /** Read end to put on the recognizer intent. Null when the mic cannot open. */
    fun start(): ParcelFileDescriptor? {
        if (Build.VERSION.SDK_INT < 33) return null
        stop()
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (min <= 0) return null
        val audio = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL,
                ENCODING,
                min * 2,
            )
        } catch (_: SecurityException) {
            return null
        }
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            return null
        }
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (_: Exception) {
            audio.release()
            return null
        }
        readSide = pipe[0]
        writeSide = pipe[1]
        record = audio
        running = true
        try {
            audio.startRecording()
        } catch (_: IllegalStateException) {
            stop()
            return null
        }
        val writer = pipe[1]
        thread = Thread({ pump(audio, writer) }, "vox-recog-mic").also { it.start() }
        return pipe[0]
    }

    /** Stop capture and close the pipe. Safe to call twice. */
    fun stop() {
        running = false
        val audio = record
        if (audio != null) {
            try {
                audio.stop()
            } catch (_: IllegalStateException) {
                // Already stopped.
            }
        }
        closeQuietly(writeSide)
        closeQuietly(readSide)
        writeSide = null
        readSide = null
        val worker = thread
        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(400)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        thread = null
        try {
            audio?.release()
        } catch (_: RuntimeException) {
            // Already released.
        }
        record = null
    }

    private fun pump(audio: AudioRecord, writer: ParcelFileDescriptor) {
        val buffer = ByteArray(3_200)
        FileOutputStream(writer.fileDescriptor).use { output ->
            while (running) {
                val count = try {
                    audio.read(buffer, 0, buffer.size)
                } catch (_: RuntimeException) {
                    break
                }
                if (count < 0) break
                if (count == 0) continue
                try {
                    output.write(buffer, 0, count)
                    output.flush()
                } catch (_: Exception) {
                    break
                }
            }
        }
        SafeLog.code("recog.mic.stop")
    }

    private fun closeQuietly(pfd: ParcelFileDescriptor?) {
        try {
            pfd?.close()
        } catch (_: Exception) {
            // Already closed.
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
