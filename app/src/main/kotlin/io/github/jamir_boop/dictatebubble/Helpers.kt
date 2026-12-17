package io.github.jamir_boop.dictatebubble

import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.math.log10

internal fun clampPosition(value: Int, screen: Int, bubble: Int): Int =
    value.coerceAtLeast(0).coerceAtMost((screen - bubble).coerceAtLeast(0))

/** MediaRecorder peak amplitude (0..32767) to a bar level: -50..0 dB maps to 0..1. */
internal fun amplitudeLevel(amplitude: Int): Float =
    if (amplitude <= 0) 0f else (1 + 20 * log10(amplitude / 32767f) / 50).coerceIn(0f, 1f)

internal fun withLeadingSpace(text: String, before: CharSequence?): String =
    if (before?.lastOrNull()?.isWhitespace() == false) " $text" else text

internal fun enabledServices(list: String?): List<String> =
    list.orEmpty().split(':').filter { it.isNotBlank() }

internal fun updateEnabledServices(list: String?, component: String, add: Boolean): String {
    val services = enabledServices(list).filterNot { it == component }.toMutableList()
    if (add) services.add(component)
    return services.joinToString(":")
}

internal fun endpoint(base: String, path: String): String = "${base.trimEnd('/')}/${path.trimStart('/')}"

internal fun httpError(code: Int, body: String): String = "HTTP $code: ${body.take(300)}"

internal fun exceptionError(error: Throwable): String = "${error.javaClass.simpleName}: ${error.message.orEmpty()}"

internal fun networkError(error: String, connected: Boolean): String =
    if (connected) error else "No network: $error"

internal fun shouldRetry(code: Int): Boolean = code == 429 || code in 500..599
// A timeout already waited the full connect or read limit; repeating it only keeps the bubble busy.
internal fun shouldRetry(error: Throwable): Boolean = error is IOException && error !is SocketTimeoutException

internal fun redact(text: String, keys: List<String>): String =
    keys.filter { it.isNotBlank() }.sortedByDescending { it.length }
        .fold(text) { result, key -> result.replace(key, "[redacted]") }

internal fun parseBaseUrls(text: String): List<String> =
    text.split(Regex("[,\\s\\p{Z}]+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun shouldFailOver(error: Throwable): Boolean =
    error is IOException && error !is java.net.MalformedURLException && error !is java.io.FileNotFoundException

internal fun endpointErrors(errors: List<Pair<String, String>>): String =
    errors.joinToString("\n") { (host, error) -> "$host: ${error.replace(Regex("[\\r\\n]+"), " ")}" }

internal fun Item.pendingRetry(now: Long) = status == Status.FAILED && networkFailure && autoRetries < 3 &&
    now - createdAt in 0..86_400_000L

internal fun nextAutoRetry(items: List<Item>, now: Long): Item? = items.filter { it.pendingRetry(now) }.maxByOrNull { it.createdAt }

// Failures from the pendingRetry window only, so old ones do not keep the Home row forever.
internal fun recentFailures(items: List<Item>, now: Long, willRetry: (Item) -> Boolean): Int =
    items.count { it.status == Status.FAILED && !willRetry(it) && it.createdAt > now - 86_400_000L }

// A field that hides or reformats its text reads as not arrived; that false "Copied" is accepted.
// Only the tail is compared: an editor may return less text than asked for after a long dictation.
internal const val CONFIRM_TAIL = 32

internal fun committedTextArrived(beforeCursor: CharSequence?, committed: String): Boolean =
    beforeCursor?.endsWith(committed.takeLast(CONFIRM_TAIL)) == true
