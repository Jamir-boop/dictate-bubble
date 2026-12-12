package io.github.jamir_boop.dictatebubble

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal class Api(private val context: Context, private val config: Config) {
    class TranscriptionFailure(message: String, val networkFailure: Boolean) : Exception(message)
    data class Transcript(val text: String, val note: String)

    private var receivedResponse = false

    fun transcribe(audio: File): Transcript {
        receivedResponse = false
        val primary = parseBaseUrls(config.transcription.base).map { config.transcription.copy(base = it) }
        require(primary.isNotEmpty()) { "Enter a transcription base URL" }
        val providers = if (config.fallback.key.isBlank()) primary else primary + config.fallback
        val multiple = providers.size > 1
        val errors = mutableListOf<Pair<String, String>>()
        for ((index, provider) in providers.withIndex()) {
            var host = "Invalid base URL"
            try {
                val url = URL(provider.base)
                require(url.host.isNotBlank()) { "Missing host" }
                host = "${url.host}:${if (url.port == -1) url.defaultPort else url.port}"
                val text = transcribe(audio, provider, multiple)
                val note = if (index == primary.size) "via fallback ${url.host}" else "via $host"
                return Transcript(text, redact(note, config.keys))
            } catch (e: Exception) {
                errors.add(host to detail(e))
                val networkFailure = shouldFailOver(e)
                if (!networkFailure || index == providers.lastIndex) {
                    throw TranscriptionFailure(endpointErrors(errors), networkFailure && !receivedResponse)
                }
            }
        }
        error("Unreachable")
    }

    private fun transcribe(audio: File, provider: Provider, multiple: Boolean): String {
        val fields = buildMap {
            put("model", provider.model)
            if (config.language.isNotBlank()) put("language", config.language)
            put("response_format", "json")
        }
        val boundary = UUID.randomUUID().toString()
        val header = buildString {
            for ((name, value) in fields) {
                append("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
            }
            append("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${audio.name}\"\r\n")
            append("Content-Type: audio/ogg\r\n\r\n")
        }.toByteArray()
        val footer = "\r\n--$boundary--\r\n".toByteArray()
        return request(provider, "audio/transcriptions", multiple) { connection ->
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setFixedLengthStreamingMode(header.size + audio.length() + footer.size)
            connection.outputStream.use { out ->
                out.write(header)
                audio.inputStream().use { it.copyTo(out) }
                out.write(footer)
            }
        }.requiredText("text")
    }

    fun clean(text: String): String {
        val body = JSONObject().put("model", config.cleanup.model).put("temperature", 0)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", config.prompt))
                .put(JSONObject().put("role", "user").put("content", text)))
            .toString().toByteArray()
        return request(config.cleanup, "chat/completions") { connection ->
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
        }.getJSONArray("choices").getJSONObject(0).getJSONObject("message").requiredText("content").also { require(it.isNotEmpty()) { "Cleanup returned no text" } }
    }

    private fun request(provider: Provider, path: String, multiple: Boolean = false, write: (HttpURLConnection) -> Unit): JSONObject {
        var httpFailure: HttpFailure? = null
        for (attempt in 1..3) {
            try {
                val url = URL(endpoint(provider.base, path))
                require(url.protocol == "https" || url.protocol == "http") { "Base URL must use HTTP or HTTPS" }
                val connection = url.openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = if (multiple) 6_000 else 15_000
                    connection.readTimeout = 180_000
                    if (provider.key.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer ${provider.key}")
                    write(connection)
                    val code = connection.responseCode
                    if (code == -1) throw IOException("No HTTP response")
                    // A body read can time out after headers. Allow failover, but not automatic replay.
                    receivedResponse = true
                    if (code !in 200..299) {
                        val max = 300 + config.keys.maxOf { it.length }
                        val body = try {
                            (connection.errorStream ?: connection.inputStream)?.bufferedReader()?.use { reader ->
                                val chars = CharArray(max)
                                var length = 0
                                while (length < max) {
                                    val count = reader.read(chars, length, max - length)
                                    if (count < 0) break
                                    length += count
                                }
                                String(chars, 0, length)
                            }.orEmpty()
                        } catch (_: IOException) {
                            ""
                        }
                        throw HttpFailure(code, httpError(code, redact(body, config.keys)))
                    }
                    return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                // A retry that loses connectivity must not send audio elsewhere after an HTTP error.
                if (e is IOException && httpFailure != null) throw httpFailure
                if (e is HttpFailure) httpFailure = e
                val retry = if (e is HttpFailure) shouldRetry(e.code) else !multiple && shouldRetry(e)
                if (!retry || attempt == 3) throw e
                Thread.sleep(if (attempt == 1) 2_000 else 5_000)
            }
        }
        error("Unreachable")
    }

    private fun detail(error: Throwable): String = when (error) {
        is HttpFailure, is TranscriptionFailure -> error.message.orEmpty()
        else -> exceptionError(error)
    }

    fun describe(error: Throwable): String {
        val connected = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        return networkError(redact(detail(error), config.keys), connected)
    }

    private fun JSONObject.requiredText(key: String): String =
        (opt(key) as? String ?: throw org.json.JSONException("Expected a string in '$key'")).trim()

    internal class HttpFailure(val code: Int, message: String) : Exception(message)
}
