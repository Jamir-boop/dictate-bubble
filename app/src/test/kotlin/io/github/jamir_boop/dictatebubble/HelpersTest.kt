package io.github.jamir_boop.dictatebubble

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpersTest {
    @Test fun failureSentencePrioritizesNetworkThenHttpStatus() {
        assertEquals(R.string.server_unreachable to null, failureSentence("router: HTTP 503", true))
        assertEquals(R.string.server_error to "401", failureSentence("HTTP 401: unauthorized", false))
        assertEquals(R.string.server_error to "503", failureSentence("router: HTTP 503", false))
        assertEquals(R.string.transcription_failed to null, failureSentence("HTTP 1234", false))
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
        assertTrue(needsAttention(recovered))
        assertEquals("8:49", recovered.recoveryTime())
        assertEquals(DictationState.COPIED, itemState(recovered))
        assertEquals("", item.copy(note = "recovered automatically, copied to clipboard").recoveryTime())
        assertFalse(needsAttention(item.copy(note = "copiado al portapapeles")))
        assertEquals(DictationState.SENDING, itemState(item.copy(status = Status.TRANSCRIBING)))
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
