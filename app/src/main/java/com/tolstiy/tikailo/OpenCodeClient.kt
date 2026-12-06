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

    suspend fun sendMessage(text: String): String = withContext(Dispatchers.IO) {
        val base = prefs.serverUrl.trim().trimEnd('/').ifBlank { Prefs.DEFAULT_SERVER_URL }
        if (prefs.apiKey.isBlank()) error("Не указан API ключ в настройках")

        val sessionId = ensureSession(base)
        sendPrompt(base, sessionId, text)
        fetchLastAssistantText(base, sessionId)
    }

    private fun ensureSession(base: String): String {
        val existing = prefs.sessionId
        if (existing.isNotBlank()) {
            // Verify session still exists; if not, create a new one.
            val check = requestBuilder("$base/api/session/$existing").get().build()
            http.newCall(check).execute().use { resp ->
                if (resp.isSuccessful) return existing
                // fall through to create new
            }
        }

        val body = JSONObject().put("title", "Толстый Тикайло").toString().toRequestBody(jsonMedia)
        val req = requestBuilder("$base/api/session").post(body).build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Не удалось создать сессию (${resp.code}): ${raw.take(300)}")
            val obj = JSONObject(raw)
            val id = obj.optString("id")
            if (id.isBlank()) error("Сервер не вернул id сессии: ${raw.take(300)}")
            prefs.sessionId = id

            // Try to set model if configured (best-effort).
            val model = prefs.model
            if (model.isNotBlank()) {
                trySetModel(base, id, model)
            }
            return id
        }
    }

    private fun trySetModel(base: String, sessionId: String, model: String) {
        try {
            // OpenCode model ref can be "provider/model" or just model id depending on setup.
            val payload = if (model.contains("/")) {
                val parts = model.split("/", limit = 2)
                JSONObject().put("providerID", parts[0]).put("modelID", parts[1])
            } else {
                JSONObject().put("modelID", model)
            }
            val body = payload.toString().toRequestBody(jsonMedia)
            val req = requestBuilder("$base/api/session/$sessionId/model").post(body).build()
            http.newCall(req).execute().use { /* ignore result */ }
        } catch (_: Throwable) {
            // Model selection is optional; ignore failures.
        }
    }

    private fun sendPrompt(base: String, sessionId: String, text: String) {
        val payload = JSONObject()
            .put("text", text)
        val body = payload.toString().toRequestBody(jsonMedia)
        val req = requestBuilder("$base/api/session/$sessionId/prompt")
            .post(body)
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                // If session was lost, reset and throw a clear error.
                if (resp.code == 404) prefs.clearSession()
                error("Ошибка запроса (${resp.code}): ${raw.take(400)}")
            }
            // Some servers return the assistant message directly; that's fine, we still fetch below.
        }
    }

    private fun fetchLastAssistantText(base: String, sessionId: String): String {
        val req = requestBuilder("$base/api/session/$sessionId/message?limit=100").get().build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Не удалось прочитать ответ (${resp.code}): ${raw.take(300)}")

            val arr = parseMessagesArray(raw)
            // Walk from end to find last assistant message with text.
            for (i in arr.length() - 1 downTo 0) {
                val item = arr.optJSONObject(i) ?: continue
                if (isAssistantMessage(item)) {
                    val text = extractText(item)
                    if (text.isNotBlank()) return text
                }
            }

            // Fallback: return any last text we can find.
            for (i in arr.length() - 1 downTo 0) {
                val item = arr.optJSONObject(i) ?: continue
                val text = extractText(item)
                if (text.isNotBlank()) return text
            }

            return "(пустой ответ)"
        }
    }

    private fun parseMessagesArray(raw: String): JSONArray {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        if (trimmed.startsWith("{")) {
            val obj = JSONObject(trimmed)
            val keys = listOf("messages", "data", "items", "result")
            for (k in keys) {
                val v = obj.opt(k)
                if (v is JSONArray) return v
            }
            // Single message object
            return JSONArray().put(obj)
        }
        return JSONArray()
    }

    private fun isAssistantMessage(item: JSONObject): Boolean {
        val role = item.optString("role")
        if (role == "assistant" || role == "model") return true
        val info = item.optJSONObject("info")
        if (info != null) {
            val r = info.optString("role")
            if (r == "assistant" || r == "model") return true
        }
        return false
    }

    private fun extractText(item: JSONObject): String {
        // Direct text field
        val direct = item.optString("text")
        if (direct.isNotBlank() && direct != "null") return direct

        // parts array (common in opencode)
        val parts = item.optJSONArray("parts")
        if (parts != null) {
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                val type = p.optString("type")
                if (type == "text" || type.isBlank()) {
                    val t = p.optString("text")
                    if (t.isNotBlank() && t != "null") {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(t)
                    }
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }

        // nested "message" / "content"
        val content = item.opt("content")
        if (content is String && content.isNotBlank()) return content
        if (content is JSONArray) {
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val c = content.optJSONObject(i) ?: continue
                val t = c.optString("text")
                if (t.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n")
                    sb.append(t)
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }

        // info.text
        val info = item.optJSONObject("info")
        if (info != null) {
            val t = info.optString("text")
            if (t.isNotBlank() && t != "null") return t
        }

        return ""
    }

    private fun requestBuilder(url: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        val key = prefs.apiKey
        if (key.isNotBlank()) {
            b.header("Authorization", "Bearer $key")
        }
        return b
    }
}
