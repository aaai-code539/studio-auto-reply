package com.studio.autoreply

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StudioConsoleEntry(
    val timestamp: String,
    val level: String,
    val message: String
)

/** Small in-memory session log. It intentionally does not fabricate system or device metrics. */
object StudioConsole {
    private const val MAX_ENTRIES = 300
    private val entries = ArrayList<StudioConsoleEntry>()
    private val formatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun info(message: String) = add("INFO", message)

    @Synchronized
    fun warn(message: String) = add("WARN", message)

    @Synchronized
    fun error(message: String) = add("ERR", message)

    @Synchronized
    fun snapshot(): List<StudioConsoleEntry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    private fun add(level: String, message: String) {
        entries.add(StudioConsoleEntry(formatter.format(Date()), level, message.take(2000)))
        while (entries.size > MAX_ENTRIES) entries.removeAt(0)
    }
}