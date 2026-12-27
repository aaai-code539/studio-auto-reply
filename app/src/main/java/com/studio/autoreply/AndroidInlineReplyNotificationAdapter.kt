package com.studio.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification

/**
 * Android notification transport adapter.
 *
 * It accepts notifications from messaging apps that expose a free-form inline
 * reply action. Platform parsing and RemoteInput delivery stay outside the
 * platform-neutral StudioScriptRuntime.
 */
internal class AndroidInlineReplyNotificationAdapter {
    data class Event(
        val eventId: String,
        val dedupeKey: String,
        val conversationKey: String,
        val incoming: String,
        val message: String,
        val room: String,
        val sender: String,
        val isGroup: Boolean,
        val action: Notification.Action,
        val remoteInput: RemoteInput
    )

    fun parse(
        sbn: StatusBarNotification,
        _receivedAt: Long
    ): Event? {
        if (sbn.packageName.startsWith(STUDIO_PACKAGE_PREFIX)) return null

        val notification = sbn.notification ?: return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null

        val extras = notification.extras ?: return null
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?.trim().orEmpty().ifBlank { "상대방" }
        val message = extractText(extras).trim()
        if (message.isBlank() || message.length > MAX_INCOMING_LENGTH) return null

        val action = findReplyAction(notification) ?: return null
        val remoteInput = action.remoteInputs
            ?.firstOrNull { it.allowFreeFormInput } ?: return null

        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString()?.trim().orEmpty()
        val room = conversationTitle.ifBlank { sender }
        val shortcutId = if (Build.VERSION.SDK_INT >= 29) notification.shortcutId else null
        val stableIdentity = when {
            !shortcutId.isNullOrBlank() -> "shortcut:$shortcutId"
            conversationTitle.isNotBlank() -> "conversation:$conversationTitle"
            else -> "title:$sender"
        }
        val eventId = sbn.key + ":" + sbn.postTime
        val dedupeKey = sbn.key + "|" + sbn.postTime + "|" + message

        return Event(
            eventId = eventId,
            dedupeKey = dedupeKey,
            conversationKey = sbn.packageName + "|" + stableIdentity,
            incoming = "상대 이름: $sender\n메시지: $message",
            message = message,
            room = room,
            sender = sender,
            isGroup = conversationTitle.isNotBlank(),
            action = action,
            remoteInput = remoteInput
        )
    }

    fun sendReply(
        context: Context,
        action: Notification.Action,
        remoteInput: RemoteInput,
        reply: String
    ) {
        val fillIn = Intent()
        val results = Bundle().apply {
            putCharSequence(remoteInput.resultKey, reply)
        }
        RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, results)
        action.actionIntent.send(context, 0, fillIn)
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val candidates = notification.actions ?: return null
        var best: Notification.Action? = null
        var bestScore = -1
        for (action in candidates) {
            val inputs = action.remoteInputs ?: continue
            if (inputs.none { it.allowFreeFormInput }) continue

            val score = if (Build.VERSION.SDK_INT >= 28 &&
                action.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY
            ) {
                2
            } else if (action.title?.toString()?.contains("답장", ignoreCase = true) == true) {
                1
            } else {
                0
            }
            if (score > bestScore) {
                best = action
                bestScore = score
                if (score == 2) break
            }
        }
        return best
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
                val messageBundle = messages[index] as? Bundle ?: continue
                val value = messageBundle.getCharSequence("text")?.toString().orEmpty()
                if (value.isNotBlank()) return value
            }
        }
        return ""
    }

    private companion object {
        const val STUDIO_PACKAGE_PREFIX = "com.studio.autoreply"
        const val MAX_INCOMING_LENGTH = 2500
    }
}
