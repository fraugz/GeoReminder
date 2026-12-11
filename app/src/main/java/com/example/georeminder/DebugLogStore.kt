package com.example.georeminder

import android.content.Context

object DebugLogStore {
    private const val PREFS = "geo_debug_logs"
    private const val KEY_LOG = "log_text"
    private const val MAX_CHARS = 24_000

    fun append(context: Context, line: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val time = java.text.SimpleDateFormat("HH:mm:ss dd/MM", java.util.Locale.getDefault())
            .format(java.util.Date())
        val entry = "[$time] $line"
        val old = prefs.getString(KEY_LOG, "").orEmpty()
        val next = if (old.isEmpty()) entry else "$old\n$entry"
        val trimmed = if (next.length > MAX_CHARS) {
            next.takeLast(MAX_CHARS)
        } else {
            next
        }
        prefs.edit().putString(KEY_LOG, trimmed).apply()
    }

    fun read(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOG, "")
            .orEmpty()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOG)
            .apply()
    }
}
