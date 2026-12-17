package io.github.jamir_boop.dictatebubble

import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpersTest {
    @Test fun amplitudeLevelMapsMinusFiftyToZeroDecibelsOntoZeroToOne() {
        assertEquals(0f, amplitudeLevel(0), 0f)
        assertEquals(0f, amplitudeLevel(-5), 0f)
        assertEquals(1f, amplitudeLevel(32767), 0.0001f)
        assertEquals(0.5f, amplitudeLevel(1842), 0.01f) // about -25 dB
        assertEquals(0f, amplitudeLevel(50), 0f) // below -50 dB
    }

    @Test fun failureSentencePrioritizesNetworkThenHttpStatus() {
        assertEquals(R.string.server_unreachable to null, failureSentence("router: HTTP 503", true))
        assertEquals(R.string.server_refused_key to "401", failureSentence("HTTP 401: unauthorized", false))
        assertEquals(R.string.server_refused_key to "403", failureSentence("HTTP 403: forbidden", false))
        assertEquals(R.string.server_failed to "503", failureSentence("router: HTTP 503", false))
        assertEquals(R.string.server_error to "429", failureSentence("HTTP 429: slow down", false))
        assertEquals(R.string.transcription_failed to null, failureSentence("HTTP 1234", false))
    }

    @Test fun committedTextArrivesOnlyWhenTheTextBeforeTheCursorEndsWithIt() {
        assertTrue(committedTextArrived("Hello world", " world"))
        assertFalse(committedTextArrived("Hello", " world"))
        assertFalse(committedTextArrived(null, " world"))
        // Cursor in the middle of existing text: only the part before the cursor counts.
        assertTrue(committedTextArrived("start dictated", " dictated"))
        assertFalse(committedTextArrived("start dictated rest", " dictated"))
        // A long dictation is confirmed by its last 32 characters, even when the editor returns only those.
        val long = " " + "word ".repeat(400) + "end."
        assertTrue(committedTextArrived(long.takeLast(33), long))
        assertFalse(committedTextArrived(long.dropLast(1).takeLast(33), long))
    }

    @Test fun homeCountsOnlyRecentFailuresThatWillNotRetry() {
        val now = 100_000_000L
        val failed = Item("a", now - 1_000, "a.ogg", 500, Status.FAILED)
        val items = listOf(failed, failed.copy(id = "b"), failed.copy(id = "retry", networkFailure = true),
            failed.copy(id = "old", createdAt = now - 86_400_000L), failed.copy(id = "done", status = Status.DONE),
            failed.copy(id = "sending", status = Status.TRANSCRIBING))
        assertEquals(2, recentFailures(items, now) { it.id == "retry" })
        assertEquals(0, recentFailures(emptyList(), now) { false })
    }

    @Test fun unchangedSettingsKeepStoredKeysAndHiddenCleanupValues() {
        val stored = Config(Provider("https://one\nhttps://two", "whisper", "real-secret"), "en",
            false, Provider("https://cleanup", "model", "cleanup-secret"), "prompt")
        assertEquals(stored, configFromForm(stored, stored.transcription, stored.language, false, stored.cleanup, stored.prompt))
        assertEquals(stored.copy(language = "es"), configFromForm(stored, stored.transcription, "es", false,
            Provider("", "", ""), ""))
    }

    @Test fun historyMapsRealItemFieldsToDisplayStates() {
        val item = Item("a", System.currentTimeMillis(), "a.ogg", 6200, Status.DONE, "text", note = "inserted with input connection")
        assertEquals(DictationState.INSERTED, itemState(item))
        assertEquals(DictationState.COPIED, itemState(item.copy(note = "copied to clipboard")))
        assertEquals(DictationState.WILL_RETRY, itemState(item.copy(status = Status.FAILED, networkFailure = true, autoRetries = 1)))
        assertEquals(DictationState.FAILED, itemState(item.copy(status = Status.FAILED, networkFailure = true, autoRetries = 3)))
        val recovered = item.copy(note = "via server\nrecuperado automáticamente, copiado al portapapeles a las 8:49")
        assertFalse(needsAttention(recovered))
        assertEquals("8:49", recovered.recoveryTime())
        assertEquals(DictationState.COPIED, itemState(recovered))
        assertEquals("", item.copy(note = "recovered automatically, copied to clipboard").recoveryTime())
        assertFalse(needsAttention(item.copy(note = "copiado al portapapeles")))
        assertEquals(DictationState.SENDING, itemState(item.copy(status = Status.TRANSCRIBING)))
        assertEquals(DictationState.INSERTED, itemState(item.copy(note = "via server\ninsertado con ACTION_SET_TEXT")))
        assertEquals(DictationState.DONE, itemState(item.copy(note = "IllegalStateException: no window")))
        assertEquals(DictationState.DONE, itemState(item.copy(text = "", note = "empty transcript")))
    }

    @Test fun pendingNetworkFailureWillRetryUntilNoAutomaticRetryIsLeft() {
        val now = 100_000_000L
        val failed = Item("a", now, "a.ogg", 500, Status.FAILED, networkFailure = true, autoRetries = 2)
        assertEquals(DictationState.WILL_RETRY, itemState(failed, willRetry = true))
        assertEquals(DictationState.FAILED, itemState(failed, willRetry = false))
        assertEquals(DictationState.FAILED, itemState(failed.copy(autoRetries = 3), willRetry = failed.copy(autoRetries = 3).pendingRetry(now)))
        assertEquals(DictationState.FAILED, itemState(failed.copy(networkFailure = false), willRetry = failed.copy(networkFailure = false).pendingRetry(now)))
    }

    @Test fun needsAttentionKeepsOnlyFailedAndWillRetryItems() {
        val item = Item("a", 1, "a.ogg", 500)
        val shown = listOf(item.copy(status = Status.FAILED), item.copy(status = Status.FAILED, networkFailure = true))
        val hidden = listOf(item.copy(status = Status.DONE, note = "recovered automatically, copied to clipboard at 8:49"),
            item.copy(status = Status.DONE), item.copy(status = Status.TRANSCRIBING), item.copy(status = Status.RECORDING))
        assertEquals(shown, (shown + hidden).filter(::needsAttention))
    }

    @Test fun noteLiteralsMatchTheStringResources() {
        val resources = listOf("values", "values-es").joinToString { File("src/main/res/$it/strings.xml").readText() }
        for (note in insertedNotes + copiedNotes) assertTrue(note, resources.contains(">$note<"))
        assertTrue(resources.contains(">recovered automatically, copied to clipboard at %1\$s<"))
        assertTrue(resources.contains(">recuperado automáticamente, copiado al portapapeles a las %1\$s<"))
    }

    @Test fun logEntryHeadingComesFromTheLeadingIsoTime() {
        assertEquals(Instant.parse("2026-12-16T18:53:02.123Z") to "Bubble service connected",
            logEntry("2026-12-16T18:53:02.123Z Bubble service connected"))
        assertEquals(Instant.parse("2026-12-16T18:53:02Z") to "Stop recorder\njava.io.IOException: x",
            logEntry("2026-12-16T18:53:02Z Stop recorder\njava.io.IOException: x"))
        assertEquals(null to "no time here", logEntry("no time here"))
        assertEquals(null to "", logEntry(""))
    }

    @Test fun unfinishedItemsBecomeRetryableFailuresAfterRestart() {
        val item = Item("a", 1, "a.ogg", 500)
        for (status in listOf(Status.RECORDING, Status.RECORDED)) {
            assertEquals(item.copy(status = Status.FAILED, error = "cut"),
                recoveredItem(item.copy(status = status), { true }, "cut", "stopped"))
            assertEquals(null, recoveredItem(item.copy(status = status), { false }, "cut", "stopped"))
        }
        assertEquals(item.copy(status = Status.FAILED, error = "stopped"),
            recoveredItem(item.copy(status = Status.TRANSCRIBING), { error("no file check") }, "cut", "stopped"))
        for (status in listOf(Status.DONE, Status.FAILED)) {
            val kept = item.copy(status = status)
            assertEquals(kept, recoveredItem(kept, { error("no file check") }, "cut", "stopped"))
        }
    }

    @Test fun positionFitsEvenIfScreenIsTooSmall() {
        assertEquals(40, clampPosition(40, 200, 56))
        assertEquals(0, clampPosition(-2, 200, 56))
        assertEquals(144, clampPosition(200, 200, 56))
        assertEquals(0, clampPosition(20, 50, 56))
    }

    @Test fun spaceOnlyFollowsNonWhitespace() {
        assertEquals(" next", withLeadingSpace("next", "t"))
        for (before in listOf(null, "", " ", "\n", "\t", " ")) {
            assertEquals("next", withLeadingSpace("next", before))
        }
    }

    @Test fun serviceListKeepsOtherComponentsInOrder() {
        assertEquals("us", updateEnabledServices(null, "us", true))
        assertEquals("", updateEnabledServices("", "us", false))
        assertEquals("a:b:a", updateEnabledServices("us:a:us::b:a", "us", false))
        assertEquals("a:b:a:us", updateEnabledServices("us:a:us::b:a", "us", true))
        assertEquals("a:other", updateEnabledServices("a:other", "us", false))
    }

    @Test fun endpointHasOneJoiningSlash() {
        assertEquals("https://host/v1/audio/transcriptions", endpoint("https://host/v1///", "/audio/transcriptions"))
        assertEquals("http://host:8330/chat/completions", endpoint("http://host:8330", "chat/completions"))
    }

    @Test fun errorsKeepSpecificDetailsAndLimitHttpBody() {
        val body = "x".repeat(300)
        assertEquals("HTTP 429: $body", httpError(429, "$body ignored"))
        val error = exceptionError(ConnectException("Connection refused"))
        assertEquals("ConnectException: Connection refused", networkError(error, true))
        assertEquals("No network: ConnectException: Connection refused", networkError(error, false))
        assertEquals("Bearer [redacted]; actual reason", redact("Bearer api-secret; actual reason", listOf("", "api-secret")))
    }

    @Test fun onlyIoOrTransientHttpErrorsAreRetried() {
        for (code in listOf(429, 500, 503, 599)) assertTrue(shouldRetry(code))
        for (code in listOf(200, 301, 401, 499, 600)) assertFalse(shouldRetry(code))
        assertTrue(shouldRetry(IOException()))
        assertTrue(shouldRetry(ConnectException()))
        assertFalse(shouldRetry(IllegalArgumentException()))
        assertFalse(shouldRetry(SocketTimeoutException()))
    }

    @Test fun baseUrlsKeepFirstOccurrenceAndOrder() {
        val lan = "http://lan:8330/v1"
        val vpn = "http://vpn:8330/v1"
        assertEquals(listOf(lan), parseBaseUrls(lan))
        assertEquals(listOf(lan, vpn, "https://third"), parseBaseUrls("  $lan,,$vpn\n$lan\thttps://third  "))
        assertEquals(listOf(lan, vpn), parseBaseUrls("$lan\u00a0$vpn"))
        assertTrue(parseBaseUrls(" ,\n ").isEmpty())
    }

    @Test fun networkFailuresAdvanceButHttpResponsesStop() {
        assertTrue(shouldFailOver(SocketTimeoutException()))
        assertTrue(shouldFailOver(ConnectException()))
        assertTrue(shouldFailOver(IOException()))
        for (code in listOf(401, 429, 500)) assertFalse(shouldFailOver(Api.HttpFailure(code, "error")))
        assertFalse(shouldFailOver(IllegalArgumentException()))
    }

    @Test fun errorsHaveOneLinePerEndpointAndOneNetworkPrefix() {
        val errors = listOf("lan:8330" to exceptionError(ConnectException("refused")),
            "vpn:8330" to httpError(503, "not\r\nready"))
        assertEquals("No network: lan:8330: ConnectException: refused\nvpn:8330: HTTP 503: not ready",
            networkError(endpointErrors(errors), false))
    }

    @Test fun oldJsonFieldsDefaultToNoAutomaticRetry() {
        val old = mapOf("id" to "a", "createdAt" to 123L, "audio" to "a.ogg", "durationMs" to 500,
            "status" to "FAILED", "error" to "timeout")
        val item = itemFromJson(old::get)
        assertFalse(item.networkFailure)
        assertEquals(0, item.autoRetries)
        val updated = old + mapOf("networkFailure" to true, "autoRetries" to 2)
        assertEquals(item.copy(networkFailure = true, autoRetries = 2), itemFromJson(updated::get))
    }

    @Test fun onlyRecentNetworkFailuresWithAttemptsLeftAreRetriedNewestFirst() {
        val now = 100_000_000L
        val item = Item("a", now, "a.ogg", 500, Status.FAILED, networkFailure = true, autoRetries = 2)
        val excluded = listOf(item.copy(status = Status.DONE), item.copy(networkFailure = false),
            item.copy(autoRetries = 3), item.copy(createdAt = now - 86_400_001), item.copy(createdAt = now + 1))
        assertEquals(null, nextAutoRetry(excluded, now))
        val oldest = item.copy(createdAt = now - 86_400_000)
        assertEquals(oldest, nextAutoRetry(excluded + oldest, now))
        assertEquals(item, nextAutoRetry(listOf(oldest, item, oldest), now))
    }
}
