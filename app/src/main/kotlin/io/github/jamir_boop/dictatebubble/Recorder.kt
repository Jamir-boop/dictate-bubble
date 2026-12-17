package io.github.jamir_boop.dictatebubble

import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File

internal class Recorder(
    private val app: App,
    file: File,
    onLimit: () -> Unit,
    onError: (String) -> Unit,
) {
    private val recorder = MediaRecorder(app)
    val startedAt: Long

    init {
        try {
            check(file.parentFile?.let { it.isDirectory || it.mkdirs() } == true) { "Could not create audio directory" }
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.OGG)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            recorder.setAudioChannels(1)
            recorder.setAudioSamplingRate(16_000)
            recorder.setAudioEncodingBitRate(32_000)
            recorder.setOutputFile(file.absolutePath)
            recorder.setMaxFileSize(24_000_000)
            recorder.setOnInfoListener { _, what, _ ->
                app.safe("Recorder info") {
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) onLimit()
                }
            }
            recorder.setOnErrorListener { _, what, extra ->
                app.safe("Recorder error") { onError(app.getString(R.string.recorder_error, what, extra)) }
            }
            recorder.prepare()
            recorder.start()
            startedAt = SystemClock.elapsedRealtime()
        } catch (e: Throwable) {
            app.safe("Release failed recorder") { recorder.release() }
            throw e
        }
    }

    fun elapsedMs() = SystemClock.elapsedRealtime() - startedAt

    // A recorder in a bad state must not stop the bubble waveform; show silence instead.
    fun level() = amplitudeLevel(try { recorder.maxAmplitude } catch (_: IllegalStateException) { 0 })

    fun stop() {
        try {
            recorder.stop()
        } finally {
            app.safe("Release recorder") { recorder.release() }
        }
    }
}
