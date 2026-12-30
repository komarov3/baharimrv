package ke.co.baharilink.baharimrv.location

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import java.io.File
import java.util.UUID
import ke.co.baharilink.baharimrv.data.local.EvidenceKind
import ke.co.baharilink.baharimrv.data.repository.EvidenceSelection

class AudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var startedAtEpochMs: Long = 0L

    val isRecording: Boolean get() = recorder != null
    var lastError: String? = null
        private set

    fun start() {
        check(recorder == null) { "A voice observation is already recording" }
        runCatching { cleanupOldCaptureTempFiles(context.cacheDir) }
        val file = File(context.cacheDir, "voice-${UUID.randomUUID()}.m4a")
        val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        try {
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96_000)
                setAudioSamplingRate(44_100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            output = file
            startedAtEpochMs = System.currentTimeMillis()
            lastError = null
        } catch (error: Exception) {
            runCatching { mediaRecorder.release() }
            runCatching { file.delete() }
            recorder = null
            output = null
            lastError = "Voice recording could not start"
            throw error
        }
    }

    /**
     * Stops and returns the recording, or null when MediaRecorder failed or the
     * output is empty. On failure the orphan temp file is deleted and recorder
     * state is cleared so `isRecording` and the UI never lie about state.
     */
    fun stop(): EvidenceSelection? {
        val mediaRecorder = recorder ?: return null
        val file = output
        recorder = null
        output = null
        try {
            mediaRecorder.stop()
        } catch (error: Exception) {
            lastError = "Recording could not be saved"
            runCatching { file?.delete() }
            return null
        } finally {
            runCatching { mediaRecorder.release() }
        }
        if (file == null || !file.isFile || file.length() <= 0L) {
            lastError = "Recording could not be saved"
            runCatching { file?.delete() }
            return null
        }
        lastError = null
        return EvidenceSelection(
            uri = Uri.fromFile(file),
            kind = EvidenceKind.VOICE,
            originalFileName = file.name,
            mimeType = "audio/mp4",
            capturedAtEpochMs = startedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }

    fun cancelRecording() {
        val mediaRecorder = recorder
        val file = output
        recorder = null
        output = null
        if (mediaRecorder != null) {
            runCatching { mediaRecorder.stop() }
            runCatching { mediaRecorder.release() }
        }
        runCatching { file?.delete() }
    }

    fun cancel() = cancelRecording()
}
