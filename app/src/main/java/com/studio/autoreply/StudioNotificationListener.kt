package com.studio.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.LinkedHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class StudioNotificationListener : NotificationListenerService() {
    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(30),
        ThreadPoolExecutor.AbortPolicy()
    )
    private val recent = LinkedHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val receivedAt = SystemClock.elapsedRealtime()
        if (sbn.packageName != KAKAO_PACKAGE) return
        if (!StudioPrefs.autoReply(this)) return

        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            .orEmpty().ifBlank { "상대방" }
        val message = extractText(extras).trim()
        if (message.isBlank() || message.length > MAX_INCOMING_LENGTH) return

        val action = findReplyAction(notification) ?: return
        val remoteInput = action.remoteInputs
            ?.firstOrNull { it.allowFreeFormInput }
            ?: return

        val identity = sbn.key + "|" + message.hashCode()
        val eventId = Integer.toHexString(identity.hashCode())
        val now = System.currentTimeMillis()
        synchronized(recent) {
            val previous = recent[identity]
            if (previous != null && now - previous < DEDUPE_WINDOW_MS) {
                Log.d(TAG, "event=$eventId dropped=duplicate")
                return
            }
            recent[identity] = now

            val iterator = recent.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > RECENT_TTL_MS) iterator.remove()
            }
            while (recent.size > MAX_RECENT_ITEMS) {
                val oldest = recent.entries.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                } else {
                    break
                }
            }
        }

        val incoming = "상대 이름: $title\n메시지: $message"
        val queuedAt = SystemClock.elapsedRealtime()
        try {
            executor.execute {
                val workerStartedAt = SystemClock.elapsedRealtime()
                var stage = "ai"
                Log.i(
                    TAG,
                    "event=$eventId started queue_wait_ms=${workerStartedAt - queuedAt} " +
                        "queue_remaining=${executor.queue.size}"
                )
                try {
                    if (!StudioPrefs.autoReply(this)) {
                        Log.i(TAG, "event=$eventId skipped=auto_reply_disabled")
                        return@execute
                    }

                    val aiStartedAt = SystemClock.elapsedRealtime()
                    val reply = AiClient.generateReply(this, incoming).trim()
                    val aiDuration = SystemClock.elapsedRealtime() - aiStartedAt
                    if (reply.isBlank() || !StudioPrefs.autoReply(this)) {
                        Log.i(TAG, "event=$eventId skipped=empty_or_disabled ai_ms=$aiDuration")
                        return@execute
                    }

                    stage = "send_submit"
                    val sendStartedAt = SystemClock.elapsedRealtime()
                    sendReply(action, remoteInput, reply.take(MAX_REPLY_LENGTH))
                    val sendSubmitDuration = SystemClock.elapsedRealtime() - sendStartedAt
                    val totalDuration = SystemClock.elapsedRealtime() - receivedAt

                    Log.i(
                        TAG,
                        "event=$eventId complete queue_wait_ms=${workerStartedAt - queuedAt} " +
                            "ai_ms=$aiDuration send_submit_ms=$sendSubmitDuration " +
                            "total_ms=$totalDuration"
                    )
                } catch (error: Exception) {
                    val elapsed = SystemClock.elapsedRealtime() - workerStartedAt
                    Log.w(
                        TAG,
                        "event=$eventId failed stage=$stage elapsed_ms=$elapsed " +
                            "error=${error.javaClass.simpleName}"
                    )
                }
            }
            Log.d(
                TAG,
                "event=$eventId queued receive_to_queue_ms=${queuedAt - receivedAt} " +
                    "queue_depth=${executor.queue.size} active=${executor.activeCount}"
            )
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            Log.w(TAG, "event=$eventId dropped=queue_full queue_depth=${executor.queue.size}")
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val candidates = notification.actions ?: return null
        return candidates
            .filter { action ->
                action.remoteInputs?.any { it.allowFreeFormInput } == true
            }
            .sortedByDescending { action ->
                if (android.os.Build.VERSION.SDK_INT >= 28 &&
                    action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY
                ) 2 else if (action.title?.toString()?.contains("답장", ignoreCase = true) == true) 1 else 0
            }
            .firstOrNull()
    }

    private fun extractText(extras: Bundle): String {
        val direct = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        if (!direct.isNullOrBlank()) return direct.toString()

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) {
            return lines.joinToString("\n") { it.toString() }
        }

        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            for (index in messages.indices.reversed()) {
                val item = messages[index]
                val messageBundle = item as? Bundle ?: continue
                val value = messageBundle.getCharSequence("text")?.toString().orEmpty()
                if (value.isNotBlank()) return value
            }
        }
        return ""
    }

    private fun sendReply(
        action: Notification.Action,
        remoteInput: RemoteInput,
        reply: String
    ) {
        val fillIn = Intent()
        val results = Bundle().apply {
            putCharSequence(remoteInput.resultKey, reply)
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, results)
        action.actionIntent.send(this, 0, fillIn)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        synchronized(recent) { recent.clear() }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "STUDIO_PERF"
        private const val KAKAO_PACKAGE = "com.kakao.talk"
        private const val MAX_INCOMING_LENGTH = 2500
        private const val MAX_REPLY_LENGTH = 1200
        private const val DEDUPE_WINDOW_MS = 45_000L
        private const val RECENT_TTL_MS = 10 * 60_000L
        private const val MAX_RECENT_ITEMS = 500
    }
}
