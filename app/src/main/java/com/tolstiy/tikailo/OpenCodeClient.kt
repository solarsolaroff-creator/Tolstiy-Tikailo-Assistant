package com.tolstiy.tikailo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class OpenCodeClient(
    private val prefs: Prefs
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val history = mutableListOf<Pair<String, String>>() // role to content

    suspend fun sendMessage(text: String, screenContext: String? = null): String = withContext(Dispatchers.IO) {
        val base = prefs.serverUrl.trim().trimEnd('/').ifBlank { Prefs.DEFAULT_SERVER_URL }
        val key = prefs.apiKey.trim()
        if (key.isBlank()) error("Не указан API ключ в настройках")

        val model = prefs.model.trim().ifBlank { DEFAULT_MODEL }

        val userText = if (!screenContext.isNullOrBlank()) {
            "$text\n\n[Текущее содержимое экрана]\n$screenContext"
        } else {
            text
        }

        history.add("user" to userText)
        // Keep last 20 messages to avoid huge payload.
        while (history.size > 20) history.removeAt(0)

        val system = buildString {
            append(SYSTEM_PROMPT)
            if (PhoneControlService.isEnabled()) {
                append("\n\n")
                append(PhoneActions.instructions())
            }
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        for ((role, content) in history) {
            messages.put(JSONObject().put("role", role).put("content", content))
        }

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)

        val body = payload.toString().toRequestBody(jsonMedia)
        val req = Request.Builder()
            .url("$base/chat/completions")
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $key")
            .post(body)
            .build()

        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                // Remove last user message from history on failure so retry is clean.
                if (history.isNotEmpty()) history.removeAt(history.lastIndex)
                error("Ошибка API (${resp.code}): ${raw.take(500)}")
            }

            val obj = JSONObject(raw)
            val content = extractContent(obj)
            if (content.isBlank()) {
                if (history.isNotEmpty()) history.removeAt(history.lastIndex)
                error("Пустой ответ от API: ${raw.take(500)}")
            }
            history.add("assistant" to content)
            return@withContext content
        }
    }

    fun clearHistory() {
        history.clear()
    }

    private fun extractContent(obj: JSONObject): String {
        // OpenAI-compatible: choices[0].message.content
        val choices = obj.optJSONArray("choices")
        if (choices != null && choices.length() > 0) {
            val choice = choices.optJSONObject(0)
            val message = choice?.optJSONObject("message")
            val content = message?.opt("content")
            if (content is String) return content.trim()
            // Some APIs return content as array of parts
            if (content is JSONArray) {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    val t = part.optString("text")
                    if (t.isNotBlank()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(t)
                    }
                }
                if (sb.isNotEmpty()) return sb.toString().trim()
            }
            // fallback: text field
            val text = choice?.optString("text").orEmpty()
            if (text.isNotBlank()) return text.trim()
        }

        // Some APIs return "output_text" or "text"
        val outputText = obj.optString("output_text", "")
        if (outputText.isNotBlank()) return outputText.trim()
        val text = obj.optString("text", "")
        if (text.isNotBlank()) return text.trim()

        return ""
    }

    companion object {
        private const val DEFAULT_MODEL = "iceman-free"
        private const val SYSTEM_PROMPT = "Ты Толстый Тикайло — дружелюбный AI-ассистент. Отвечай по делу, понятно и на языке пользователя."
    }
}
