package com.studio.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StudioNotificationListener : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val recent = LinkedHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.kakao.talk") return
        if (!StudioPrefs.autoReply(this)) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extractText(extras).trim()
        if (text.isBlank() || title.isBlank()) return
        if (text.length > 2500) return

        val action = notification.actions
            ?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
            ?: return

        val identity = sbn.key + "|" + text.hashCode()
        val now = System.currentTimeMillis()
        synchronized(recent) {
            val previous = recent[identity]
            if (previous != null && now - previous < TimeUnit.SECONDS.toMillis(45)) return
            recent[identity] = now
            val iterator = recent.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > TimeUnit.MINUTES.toMillis(10)) iterator.remove()
            }
        }

        val incoming = "상대 이름: $title\n메시지: $text"
        executor.execute {
            try {
                val reply = AiClient.generateReply(this, incoming)
                sendReply(action, reply)
            } catch (_: Exception) {
                // 실패한 알림은 자동 재시도하지 않아 중복 발송을 방지합니다.
            }
        }
    }

    private fun extractText(extras: Bundle): String {
        val direct = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        if (!direct.isNullOrBlank()) return direct.toString()

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) return lines.joinToString("\n") { it.toString() }

        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            val last = messages.lastOrNull() as? Bundle
            return last?.getCharSequence("text")?.toString().orEmpty()
        }
        return ""
    }

    private fun sendReply(action: Notification.Action, reply: String) {
        val remoteInputs = action.remoteInputs ?: return
        if (remoteInputs.isEmpty()) return
        val fillIn = Intent()
        val results = Bundle()
        remoteInputs.forEach { input -> results.putCharSequence(input.resultKey, reply) }
        RemoteInput.addResultsToIntent(remoteInputs, fillIn, results)
        action.actionIntent.send(this, 0, fillIn)
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
