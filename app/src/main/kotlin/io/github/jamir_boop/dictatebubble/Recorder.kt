package io.github.jamir_boop.dictatebubble

import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File
import kotlin.math.log10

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

    fun level(): Float {
        val amplitude = recorder.maxAmplitude
        if (amplitude <= 0) return 0f
        val decibels = 20 * log10(amplitude / 32767f)
        return (1 + decibels / 50).coerceIn(0f, 1f)
    }

    fun stop() {
        try {
            recorder.stop()
        } finally {
            app.safe("Release recorder") { recorder.release() }
        }
    }
}
