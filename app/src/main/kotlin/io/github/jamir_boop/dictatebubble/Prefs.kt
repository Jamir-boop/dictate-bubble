package io.github.jamir_boop.dictatebubble

import android.content.Context

internal data class Provider(val base: String, val model: String, val key: String)

internal data class Config(
    val transcription: Provider,
    val language: String,
    val cleanupEnabled: Boolean,
    val cleanup: Provider,
    val prompt: String,
) {
    val keys get() = listOf(transcription.key, cleanup.key)
}

internal class Prefs(context: Context) {
    val store = context.getSharedPreferences("dictate", Context.MODE_PRIVATE)

    fun config() = Config(
        Provider(read("base", GROQ), read("model", WHISPER), read("key")),
        read("language"),
        store.getBoolean("cleanupEnabled", false),
        Provider(read("cleanupBase", GROQ), read("cleanupModel", "openai/gpt-oss-120b"), read("cleanupKey")),
        read("prompt", PROMPT),
    )

    fun save(config: Config) {
        store.edit()
            .putString("base", config.transcription.base)
            .putString("model", config.transcription.model)
            .putString("key", config.transcription.key)
            .putString("language", config.language)
            .putBoolean("cleanupEnabled", config.cleanupEnabled)
            .putString("cleanupBase", config.cleanup.base)
            .putString("cleanupModel", config.cleanup.model)
            .putString("cleanupKey", config.cleanup.key)
            .putString("prompt", config.prompt)
            .apply()
    }

    private fun read(key: String, default: String = "") = store.getString(key, default).orEmpty()

    private companion object {
        const val WHISPER = "whisper-large-v3-turbo"
        const val GROQ = "https://api.groq.com/openai/v1"
        const val PROMPT = "Fix punctuation, capitalization and obvious transcription errors in the dictated text. Keep its language, wording and meaning. Return only the corrected text."
    }
}
