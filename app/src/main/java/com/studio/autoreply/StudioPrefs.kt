package com.studio.autoreply

import android.content.Context

object StudioPrefs {
    private const val PREFS = "studio_settings"
    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(context: Context, key: String, fallback: String): String =
        prefs(context).getString(key, fallback) ?: fallback

    fun set(context: Context, key: String, value: String) {
        prefs(context).edit().putString(key, value).apply()
    }

    fun quickRepliesEnabled(context: Context): Boolean =
        prefs(context).getBoolean("quick_replies_enabled", true)

    fun setQuickRepliesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("quick_replies_enabled", enabled).apply()
    }

    fun setQuickReplyTiming(context: Context, queueWaitMs: Long, handlerMs: Long, totalMs: Long) {
        require(queueWaitMs >= 0 && handlerMs >= 0 && totalMs >= 0)
        prefs(context).edit()
            .putLong("last_quick_queue_wait_ms", queueWaitMs)
            .putLong("last_quick_handler_ms", handlerMs)
            .putLong("last_quick_total_ms", totalMs)
            .apply()
    }

    fun quickReplyTiming(context: Context): Triple<Long, Long, Long>? {
        val storage = prefs(context)
        if (!storage.contains("last_quick_handler_ms")) return null
        return Triple(
            storage.getLong("last_quick_queue_wait_ms", 0L),
            storage.getLong("last_quick_handler_ms", 0L),
            storage.getLong("last_quick_total_ms", 0L)
        )
    }

    fun autoReply(context: Context): Boolean =
        prefs(context).getBoolean("auto_reply", false)

    fun setAutoReply(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("auto_reply", enabled).apply()
    }

    fun botScriptEnabled(context: Context): Boolean =
        prefs(context).getBoolean("bot_script_enabled", false)

    fun setBotScriptEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("bot_script_enabled", enabled).apply()
    }

    fun activeBotScriptId(context: Context): String? =
        prefs(context).getString("active_bot_script_id", null)

    fun setActiveBotScriptId(context: Context, id: String?) {
        prefs(context).edit().putString("active_bot_script_id", id).apply()
    }

    fun dataTransferConsent(context: Context): Boolean =
        prefs(context).getBoolean("data_transfer_consent", false)

    fun setDataTransferConsent(context: Context, accepted: Boolean) {
        prefs(context).edit().putBoolean("data_transfer_consent", accepted).apply()
    }
}
