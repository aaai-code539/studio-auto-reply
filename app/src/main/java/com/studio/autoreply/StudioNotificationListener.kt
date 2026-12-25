package com.studio.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.ArrayDeque
import java.util.LinkedHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class StudioNotificationListener : NotificationListenerService() {
    private val executor = ThreadPoolExecutor(
        MAX_WORKERS,
        MAX_WORKERS,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(MAX_CONVERSATIONS),
        ThreadPoolExecutor.AbortPolicy()
    )

    private val schedulerLock = Any()
    private val conversationQueues = HashMap<String, ArrayDeque<PendingReply>>()
    private val activeConversations = HashSet<String>()
    private var pendingCount = 0

    private val recent = LinkedHashMap<String, Long>()
    private val botRuntime by lazy { MessengerBotCompatRuntime(this) }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val receivedAt = SystemClock.elapsedRealtimeNanos()
        if (sbn.packageName != KAKAO_PACKAGE) return
        val botMode = StudioPrefs.botScriptEnabled(this)
        val aiMode = StudioPrefs.autoReply(this) && StudioPrefs.dataTransferConsent(this)
        if (!botMode && !aiMode) return

        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            .orEmpty().ifBlank { "상대방" }
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)\n            ?.toString()?.trim().orEmpty()\n        val message = extractText(extras).trim()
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

        val conversationKey = resolveConversationKey(sbn, extras, title)
        val incoming = "상대 이름: $title\n메시지: $message"
        val queuedAt = SystemClock.elapsedRealtime()
        val task = PendingReply(
            eventId = eventId,
            incoming = incoming,
            action = action,
            remoteInput = remoteInput,
            receivedAt = receivedAt,
            queuedAt = queuedAt,
            room = title,
            message = message
        )

        val accepted = enqueue(conversationKey, task)
        if (!accepted) {
            Log.w(TAG, "event=$eventId dropped=queue_full pending=$pendingCount")
            return
        }

        Log.d(
            TAG,
            "event=$eventId queued receive_to_queue_ms=${toMillis(queuedAt - receivedAt)} " +
                "pending=$pendingCount active_conversations=${activeConversations.size} " +
                "workers=${executor.activeCount}"
        )
    }

    private fun toMillis(nanos: Long): Double = nanos / 1_000_000.0

    private fun enqueue(conversationKey: String, task: PendingReply): Boolean {
        synchronized(schedulerLock) {
            val queue = conversationQueues.getOrPut(conversationKey) { ArrayDeque() }
            if (queue.size >= MAX_PENDING_PER_CONVERSATION || pendingCount >= MAX_PENDING_TOTAL) {
                if (queue.isEmpty()) conversationQueues.remove(conversationKey)
                return false
            }

            queue.addLast(task)
            pendingCount++

            if (activeConversations.add(conversationKey)) {
                try {
                    executor.execute { drainConversation(conversationKey) }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    activeConversations.remove(conversationKey)
                    val rejected = conversationQueues.remove(conversationKey)
                    if (rejected != null) pendingCount -= rejected.size
                    return false
                }
            }
            return true
        }
    }

    private fun drainConversation(conversationKey: String) {
        while (true) {
            val task = synchronized(schedulerLock) {
                val queue = conversationQueues[conversationKey]
                if (queue == null || queue.isEmpty()) {
                    conversationQueues.remove(conversationKey)
                    activeConversations.remove(conversationKey)
                    null
                } else {
                    pendingCount--
                    queue.removeFirst()
                }
            } ?: return

            processReply(task)
        }
    }

    private fun processReply(task: PendingReply) {
        val workerStartedAt = SystemClock.elapsedRealtime()
        var stage = "ai"
        Log.i(
            TAG,
            "event=${task.eventId} started queue_wait_ms=${toMillis(workerStartedAt - task.queuedAt)} " +
                "queue_remaining=$pendingCount workers=${executor.activeCount}"
        )
        try {
            if (StudioPrefs.botScriptEnabled(this)) {
                stage = "bot_script"
                val scriptId = StudioPrefs.activeBotScriptId(this)
                    ?: throw IllegalStateException("활성 MessengerBot 스크립트가 지정되지 않았습니다.")
                val repository = ScriptRepository(this)
                val script = repository.list().firstOrNull { it.id == scriptId }
                    ?: throw IllegalStateException("활성 봇 스크립트를 찾을 수 없습니다.")
                if (script.language != ScriptLanguage.JAVASCRIPT) {
                    throw IllegalStateException("MessengerBot API1/API2는 JavaScript 스크립트만 지원합니다.")
                }
                val document = repository.read(script.id, script.language, script.name)
                val result = botRuntime.dispatch(
                    scriptId = document.id,
                    source = document.content,
                    room = task.room,
                    message = task.message,
                    sender = task.room,
                    isGroup = false,
                    conversationId = task.eventId
                ) { replyText ->
                    sendReply(task.action, task.remoteInput, replyText.take(MAX_REPLY_LENGTH))
                }
                if (!result.success) throw IllegalStateException(result.error ?: "봇 스크립트 실행 실패")
                Log.i(TAG, "event=${task.eventId} bot_script_complete runtime_ms=${result.durationMillis}")
                return
            }

            if (!StudioPrefs.autoReply(this) || !StudioPrefs.dataTransferConsent(this)) {
                Log.i(TAG, "event=${task.eventId} skipped=auto_reply_or_consent_disabled")
                return
            }

            val aiStartedAt = SystemClock.elapsedRealtime()
            val reply = AiClient.generateReply(this, task.incoming, task.eventId).trim()
            val aiDuration = SystemClock.elapsedRealtimeNanos() - aiStartedAt
            if (reply.isBlank() || !StudioPrefs.autoReply(this) || !StudioPrefs.dataTransferConsent(this)) {
                Log.i(TAG, "event=${task.eventId} skipped=empty_or_disabled ai_ms=$aiDuration")
                return
            }

            stage = "send_submit"
            val sendStartedAt = SystemClock.elapsedRealtime()
            sendReply(task.action, task.remoteInput, reply.take(MAX_REPLY_LENGTH))
            val sendSubmitDuration = SystemClock.elapsedRealtimeNanos() - sendStartedAt
            val totalDuration = SystemClock.elapsedRealtimeNanos() - task.receivedAt

            Log.i(
                TAG,
                "event=${task.eventId} complete " +
                    "queue_wait_ms=${workerStartedAt - task.queuedAt} " +
                    "ai_ms=${toMillis(aiDuration)} send_submit_ms=${toMillis(sendSubmitDuration)} " +
                    "total_ms=${toMillis(totalDuration)}"
            )
        } catch (error: Exception) {
            val elapsed = SystemClock.elapsedRealtimeNanos() - workerStartedAt
            Log.w(
                TAG,
                "event=${task.eventId} failed stage=$stage elapsed_ms=${toMillis(elapsed)} " +
                    "error=${error.javaClass.simpleName}"
            )
        }
    }

    private fun resolveConversationKey(
        sbn: StatusBarNotification,
        extras: Bundle,
        title: String
    ): String {
        val shortcutId = if (Build.VERSION.SDK_INT >= 29) sbn.notification.shortcutId else null
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString()?.trim().orEmpty()

        val stableIdentity = when {
            !shortcutId.isNullOrBlank() -> "shortcut:$shortcutId"
            conversationTitle.isNotBlank() -> "conversation:$conversationTitle"
            else -> "title:$title"
        }
        return "${sbn.packageName}|$stableIdentity"
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val candidates = notification.actions ?: return null
        return candidates
            .filter { action ->
                action.remoteInputs?.any { it.allowFreeFormInput } == true
            }
            .sortedByDescending { action ->
                if (Build.VERSION.SDK_INT >= 28 &&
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
        synchronized(schedulerLock) {
            conversationQueues.clear()
            activeConversations.clear()
            pendingCount = 0
        }
        synchronized(recent) { recent.clear() }
        super.onDestroy()
    }

    private data class PendingReply(
        val eventId: String,
        val incoming: String,
        val action: Notification.Action,
        val remoteInput: RemoteInput,
        val receivedAt: Long,
        val queuedAt: Long,
        val room: String,
        val message: String
    )

    companion object {
        private const val TAG = "STUDIO_PERF"
        private const val KAKAO_PACKAGE = "com.kakao.talk"
        private const val MAX_INCOMING_LENGTH = 2500
        private const val MAX_REPLY_LENGTH = 1200
        private const val DEDUPE_WINDOW_MS = 45_000L
        private const val RECENT_TTL_MS = 10 * 60_000L
        private const val MAX_RECENT_ITEMS = 500
        private const val MAX_WORKERS = 3
        private const val MAX_CONVERSATIONS = 60
        private const val MAX_PENDING_TOTAL = 60
        private const val MAX_PENDING_PER_CONVERSATION = 10
    }
}
