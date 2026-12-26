package com.studio.autoreply

import java.util.LinkedHashMap

internal enum class AdmissionResult {
    ACCEPTED,
    DUPLICATE,
    QUEUE_FULL
}

/**
 * Serializes duplicate detection with queue admission. A key is remembered only
 * after enqueue() confirms that the task was accepted.
 */
internal class NotificationAdmissionGate(
    private val dedupeWindowMs: Long,
    private val retentionMs: Long,
    private val maxEntries: Int
) {
    private val lock = Any()
    private val recent = LinkedHashMap<String, Long>()

    init {
        require(dedupeWindowMs > 0)
        require(retentionMs >= dedupeWindowMs)
        require(maxEntries > 0)
    }

    fun admit(key: String, nowElapsedMs: Long, enqueue: () -> Boolean): AdmissionResult {
        require(key.isNotBlank())
        require(nowElapsedMs >= 0)

        synchronized(lock) {
            val previous = recent[key]
            if (previous != null && nowElapsedMs >= previous &&
                nowElapsedMs - previous < dedupeWindowMs
            ) {
                return AdmissionResult.DUPLICATE
            }

            if (!enqueue()) return AdmissionResult.QUEUE_FULL

            recent[key] = nowElapsedMs
            val iterator = recent.entries.iterator()
            while (iterator.hasNext()) {
                val timestamp = iterator.next().value
                if (nowElapsedMs >= timestamp && nowElapsedMs - timestamp > retentionMs) {
                    iterator.remove()
                }
            }

            while (recent.size > maxEntries) {
                val oldest = recent.entries.iterator()
                if (!oldest.hasNext()) break
                oldest.next()
                oldest.remove()
            }
            return AdmissionResult.ACCEPTED
        }
    }
}
