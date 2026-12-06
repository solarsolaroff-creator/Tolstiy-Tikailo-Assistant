package com.tolstiy.tikailo

import android.content.Context

class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("tolstiy_tikailo_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL)?.trim().orEmpty().ifBlank { DEFAULT_SERVER_URL }
        set(value) = prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var model: String
        get() = prefs.getString(KEY_MODEL, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim()).apply()

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var sessionId: String
        get() = prefs.getString(KEY_SESSION_ID, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_SESSION_ID, value.trim()).apply()

    var bubbleShape: String
        get() = prefs.getString(KEY_BUBBLE_SHAPE, BubbleShape.CIRCLE.name).orEmpty()
        set(value) = prefs.edit().putString(KEY_BUBBLE_SHAPE, value).apply()

    fun clearSession() {
        prefs.edit().remove(KEY_SESSION_ID).apply()
    }

    companion object {
        const val DEFAULT_SERVER_URL = "https://opencode.ai/zen/v1"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL = "model"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SESSION_ID = "session_id"
        private const val KEY_BUBBLE_SHAPE = "bubble_shape"
    }
}
