package com.pdfdoc.pdftotext.data

import android.content.Context

data class AiConfig(
    val provider: String, // "gemini" | "openrouter" | "openai"
    val apiKey: String,
    val model: String,    // blank/"auto" = auto-select working free model
    val baseUrl: String   // blank = provider default
) {
    fun effectiveBaseUrl(): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isNotEmpty()) return trimmed
        return defaultBaseUrl(provider)
    }

    companion object {
        fun defaultBaseUrl(provider: String): String = when (provider) {
            "openrouter" -> "https://openrouter.ai/api/v1"
            "openai" -> "https://api.openai.com/v1"
            else -> "https://generativelanguage.googleapis.com/v1beta"
        }
    }
}

class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences("ai_settings", Context.MODE_PRIVATE)

    fun get(): AiConfig? = if (!prefs.contains("provider")) null else AiConfig(
        provider = prefs.getString("provider", "gemini") ?: "gemini",
        apiKey = prefs.getString("apiKey", "") ?: "",
        model = prefs.getString("model", "") ?: "",
        baseUrl = prefs.getString("baseUrl", "") ?: ""
    )

    fun save(c: AiConfig) {
        prefs.edit()
            .putString("provider", c.provider)
            .putString("apiKey", c.apiKey.trim())
            .putString("model", c.model.trim())
            .putString("baseUrl", c.baseUrl.trim())
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}
