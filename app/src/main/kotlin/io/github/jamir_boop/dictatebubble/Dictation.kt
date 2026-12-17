package io.github.jamir_boop.dictatebubble

import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

internal class Dictation(private val app: App) {
    private val worker = Executors.newSingleThreadExecutor()
    private val history = History(app.filesDir) { app.log("History file was damaged and moved to history.bad.json", it) }
    var items: List<Item> = emptyList()
        private set
    var busy = false
        private set
    var lastResult: Status? = null
        private set

    fun audio(item: Item): File = history.audio(item)

    fun recover() = work("Recover history") {
        val rows = history.read()
        val repaired = rows.mapNotNull { item ->
            when (item.status) {
                Status.RECORDING -> if (audio(item).length() > 0) {
                    item.copy(status = Status.FAILED, error = app.getString(R.string.recording_interrupted))
                } else {
                    audio(item).delete()
                    null
                }
                Status.TRANSCRIBING -> item.copy(status = Status.FAILED, error = app.getString(R.string.interrupted))
                else -> item
            }
        }
        publish(if (rows == repaired) rows else history.save(repaired))
    }

    fun reserve(item: Item, ready: (String?) -> Unit) = work("Save recording entry") {
        val error = try {
            publish(history.put(item))
            null
        } catch (e: Exception) {
            app.log("Save recording entry", e)
            publicError(e)
        }
        onMain("Start reserved recording") { ready(error) }
    }

    fun discard(item: Item) = work("Discard recording") {
        audio(item).delete()
        publish(history.save(history.read().filterNot { it.id == item.id }))
    }

    fun preserve(item: Item) = work("Save recording") { publish(history.put(item)) }

    fun transcribe(item: Item) = start(item.id, recording = item)

    fun retry(id: String) {
        if (app.bubble?.recording == true) return
        start(id)
    }

    private var retryableIds = emptySet<String>()
    fun canRetry(item: Item) = !busy && app.bubble?.recording != true && item.id in retryableIds
    fun willRetry(item: Item, now: Long) = item.pendingRetry(now) && item.id in retryableIds

    // Try each recording only once per network event.
    private val attempted = mutableSetOf<String>()
    private val resumeRetries = Runnable { app.safe("Continue network retries") { retryNext() } }
    private var auto = false

    fun retryPendingNetworkFailures() {
        attempted.clear()
        retryNext()
    }

    private fun retryNext() {
        app.main.removeCallbacks(resumeRetries)
        val candidates = items.filter { it.id in retryableIds && it.id !in attempted }
        val item = nextAutoRetry(candidates, System.currentTimeMillis()) ?: return
        if (busy || app.bubble?.recording == true) {
            app.main.postDelayed(resumeRetries, 30_000)
            return
        }
        attempted.add(item.id)
        start(item.id, automatic = true)
    }

    private fun start(id: String, recording: Item? = null, automatic: Boolean = false) {
        if (busy) return
        auto = automatic
        busy = true
        lastResult = null
        app.changed()
        work("Transcribe recording") {
            var item: Item? = recording
            try {
                if (recording != null) publish(history.put(recording))
                val source = recording ?: history.read().find { it.id == id }
                if (source == null || source.status == Status.RECORDING) {
                    finish(Status.FAILED)
                    return@work
                }
                item = source.copy(status = Status.TRANSCRIBING, error = "", networkFailure = false,
                    autoRetries = if (automatic) source.autoRetries + 1 else source.autoRetries)
                publish(history.put(item))
                val config = app.prefs.config()
                val api = Api(app, config)
                val transcript = try {
                    require(audio(source).length() > 0) { app.getString(R.string.audio_missing) }
                    api.transcribe(audio(source))
                } catch (e: Exception) {
                    val error = api.describe(e)
                    app.log(error, failure = true)
                    fail(item.copy(networkFailure = e is Api.TranscriptionFailure && e.networkFailure), error)
                    return@work
                }
                val raw = transcript.text
                var note = transcript.note
                val text = if (config.cleanupEnabled && raw.isNotEmpty()) {
                    try {
                        api.clean(raw)
                    } catch (e: Exception) {
                        note += "\n" + app.getString(R.string.cleanup_failed, api.describe(e))
                        app.log(note, failure = true)
                        raw
                    }
                } else raw
                val result = item.copy(status = Status.DONE, text = text, note = note)
                // Keep the result even if the process stops during insertion.
                publish(history.put(result))
                deliver(result, retry = recording == null)
            } catch (e: Throwable) {
                app.log("Transcribe recording", e)
                fail(item, publicError(e))
            }
        }
    }

    private fun deliver(result: Item, retry: Boolean) = onMain("Deliver transcript") {
        val destination = try {
            if (result.text.isEmpty()) {
                app.getString(R.string.empty_transcript)
            } else if (auto) {
                app.copy(result.text, showToast = false)
                app.safe("Recovery notification") { app.notifications.recovered(result.id, result.text) }
                app.getString(R.string.recovered_note, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()))
            } else {
                app.bubble?.insert(result.text, retry) ?: run {
                    app.copy(result.text)
                    app.getString(R.string.copied_note)
                }
            }
        } catch (e: Throwable) {
            app.log("Deliver transcript", e)
            publicError(e)
        }
        work("Save insertion result") {
            try {
                val note = listOf(result.note, destination).filter { it.isNotEmpty() }.joinToString("\n")
                publish(history.put(result.copy(note = note)))
                app.notifications.clearFailure(result.id)
            } finally {
                finish(Status.DONE)
            }
        }
    }

    private fun fail(item: Item?, error: String) {
        try {
            if (item != null) {
                try {
                    publish(history.put(item.copy(status = Status.FAILED, error = error)))
                } finally {
                    app.notifications.transcriptionFailed(item.id, error)
                }
            }
        } finally {
            finish(Status.FAILED)
        }
    }

    private fun finish(result: Status) = onMain("Finish transcription") {
        lastResult = result
        busy = false
        app.changed()
        if (auto) retryNext()
    }

    private fun publish(rows: List<Item>) {
        // Check files on the history worker, not when a row scrolls into view.
        val retryable = rows.filter { it.status == Status.FAILED && audio(it).length() > 0 }.mapTo(mutableSetOf()) { it.id }
        onMain("Publish history") {
            items = rows
            retryableIds = retryable
            app.changed()
        }
    }

    private fun publicError(e: Throwable) = redact(exceptionError(e), app.prefs.config().keys)

    private fun work(label: String, action: () -> Unit) {
        worker.execute { app.safe(label, action) }
    }

    private fun onMain(label: String, action: () -> Unit) {
        app.main.post { app.safe(label, action) }
    }
}
