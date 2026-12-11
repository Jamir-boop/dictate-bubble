package io.github.jamir_boop.dictatebubble

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpersTest {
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
}
