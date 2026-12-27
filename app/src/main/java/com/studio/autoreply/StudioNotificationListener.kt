package com.studio.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.ArrayDeque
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

    private val scriptRuntime by lazy { StudioScriptRuntime() }
    private val notificationAdapter = AndroidInlineReplyNotificationAdapter()
    private val schedulerLock = Any()
    private val conversationQueues = HashMap<String, ArrayDeque<PendingReply>>()
    private val activeConversations = HashSet<String>()
    private val scriptCacheLock = Any()
    @Volatile private var cachedAutomationScript: CachedAutomationScript? = null
    private var pendingCount = 0

    private val admissionGate = NotificationAdmissionGate(
        DEDUPE_WINDOW_MS,
        RECENT_TTL_MS,
        MAX_RECENT_ITEMS
    )

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val receivedAt = SystemClock.elapsedRealtime()
        val automationMode = StudioPrefs.automationEnabled(this)
        val aiMode = StudioPrefs.autoReply(this) && StudioPrefs.dataTransferConsent(this)
        if (!automationMode && !aiMode) return

        val event = notificationAdapter.parse(sbn, receivedAt) ?: return
        val queuedAt = SystemClock.elapsedRealtime()
        val task = PendingReply(
            eventId = event.eventId,
            incoming = event.incoming,
            message = event.message,
            action = event.action,
            remoteInput = event.remoteInput,
            receivedAt = receivedAt,
            queuedAt = queuedAt,
            room = event.room,
            sender = event.sender,
            isGroup = event.isGroup
        )
        val eventId = event.eventId
        val dedupeKey = event.dedupeKey
        val conversationKey = event.conversationKey

        when (admissionGate.admit(dedupeKey, queuedAt) {
            enqueue(conversationKey, task)
        }) {
            AdmissionResult.DUPLICATE -> {
                Log.d(TAG, "event=$eventId dropped=duplicate")
                return
            }
            AdmissionResult.QUEUE_FULL -> {
                Log.w(TAG, "event=$eventId dropped=queue_full ${schedulerSnapshot()}")
                return
            }
            AdmissionResult.ACCEPTED -> Unit
        }
        Log.d(
            TAG,
            "event=$eventId queued receive_to_queue_ms=${queuedAt - receivedAt} " +
                "${schedulerSnapshot()} workers=${executor.activeCount}"
        )
    }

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
        var exitedNormally = false
        try {
            while (true) {
                val task = synchronized(schedulerLock) {
                    val queue = conversationQueues[conversationKey]
                    if (queue == null || queue.isEmpty()) {
                        conversationQueues.remove(conversationKey)
                        activeConversations.remove(conversationKey)
                        exitedNormally = true
                        null
                    } else {
                        pendingCount--
                        queue.removeFirst()
                    }
                } ?: return

                processReply(task)
            }
        } finally {
            if (!exitedNormally) {
                synchronized(schedulerLock) {
                    if (activeConversations.remove(conversationKey)) {
                        val queue = conversationQueues[conversationKey]
                        if (queue == null || queue.isEmpty()) {
                            conversationQueues.remove(conversationKey)
                        } else if (activeConversations.add(conversationKey)) {
                            try {
                                executor.execute { drainConversation(conversationKey) }
                            } catch (error: java.util.concurrent.RejectedExecutionException) {
                                activeConversations.remove(conversationKey)
                                val rejected = conversationQueues.remove(conversationKey)
                                if (rejected != null) pendingCount -= rejected.size
                                Log.w(
                                    TAG,
                                    "conversation_worker_resubmit_rejected " +
                                        "error=${error.javaClass.simpleName}"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun schedulerSnapshot(): String = synchronized(schedulerLock) {
        "pending=$pendingCount active_conversations=${activeConversations.size}"
    }

    private fun processReply(task: PendingReply) {
        val workerStartedAt = SystemClock.elapsedRealtime()
        var stage = "ai"
        Log.i(
            TAG,
            "event=${task.eventId} started queue_wait_ms=${workerStartedAt - task.queuedAt} " +
                "queue_remaining=$pendingCount workers=${executor.activeCount}"
        )
        try {
            if (StudioPrefs.automationEnabled(this)) {
                stage = "bot_script"
                val scriptId = StudioPrefs.activeScriptId(this)
                    ?: throw IllegalStateException("활성 자동화 스크립트가 지정되지 않았습니다.")
                val scriptLoadStartedAt = SystemClock.elapsedRealtime()
                val document = loadAutomationScript(scriptId)
                val scriptLoadMs = SystemClock.elapsedRealtime() - scriptLoadStartedAt
                val replySubmitted = java.util.concurrent.atomic.AtomicBoolean(false)
                var sendSubmitMs = 0L
                val result = scriptRuntime.dispatch(
                    id = document.id,
                    scriptSource = document.content,
                    room = task.room,
                    message = task.message,
                    sender = task.sender,
                    isGroup = task.isGroup
                ) { replyText ->
                    val replyAction = task.action ?: throw IllegalStateException("이 알림에는 답장 액션이 없습니다.")
                    val input = task.remoteInput ?: throw IllegalStateException("이 알림에는 텍스트 답장 입력란이 없습니다.")
                    if (!replySubmitted.compareAndSet(false, true)) {
                        throw IllegalStateException("한 메시지 이벤트에는 한 번만 답장할 수 있습니다.")
                    }
                    val sendStartedAt = SystemClock.elapsedRealtime()
                    notificationAdapter.sendReply(this, replyAction, input, replyText.take(MAX_REPLY_LENGTH))
                    sendSubmitMs = SystemClock.elapsedRealtime() - sendStartedAt
                }
                if (!result.success) throw IllegalStateException(result.error ?: "봇 스크립트 실행 실패")
                val totalMs = SystemClock.elapsedRealtime() - task.receivedAt
                Log.i(
                    TAG,
                    "event=${task.eventId} bot_script_complete " +
                        "script_load_ms=$scriptLoadMs runtime_ms=${result.durationMillis} " +
                        "send_submit_ms=$sendSubmitMs total_ms=$totalMs"
                )
                return
            }

            if (!StudioPrefs.autoReply(this) || !StudioPrefs.dataTransferConsent(this)) {
                Log.i(TAG, "event=${task.eventId} skipped=auto_reply_or_consent_disabled")
                return
            }

            val replyAction = task.action ?: return
            val input = task.remoteInput ?: return
            val aiStartedAt = SystemClock.elapsedRealtime()
            val reply = AiClient.generateReply(this, task.incoming, task.eventId).trim()
            val aiDuration = SystemClock.elapsedRealtime() - aiStartedAt
            if (reply.isBlank() || !StudioPrefs.autoReply(this) || !StudioPrefs.dataTransferConsent(this)) {
                Log.i(TAG, "event=${task.eventId} skipped=empty_or_disabled ai_ms=$aiDuration")
                return
            }

            stage = "send_submit"
            val sendStartedAt = SystemClock.elapsedRealtime()
            notificationAdapter.sendReply(this, replyAction, input, reply.take(MAX_REPLY_LENGTH))
            val sendSubmitDuration = SystemClock.elapsedRealtime() - sendStartedAt
            val totalDuration = SystemClock.elapsedRealtime() - task.receivedAt

            Log.i(
                TAG,
                "event=${task.eventId} complete " +
                    "queue_wait_ms=${workerStartedAt - task.queuedAt} " +
                    "ai_ms=$aiDuration send_submit_ms=$sendSubmitDuration " +
                    "total_ms=$totalDuration"
            )
        } catch (error: Exception) {
            val elapsed = SystemClock.elapsedRealtime() - workerStartedAt
            Log.w(
                TAG,
                "event=${task.eventId} failed stage=$stage elapsed_ms=$elapsed " +
                    "error=${error.javaClass.simpleName}"
            )
        }
    }

    /**
     * Reuses the active script source when its revision is unchanged.
     * Cache validation and repository writes share one lock, preventing stale cache hits.
     */
    private fun loadAutomationScript(scriptId: String): ScriptDocument {
        val startedAt = SystemClock.elapsedRealtimeNanos()
        var cacheResult = "miss"
        val document = synchronized(scriptCacheLock) {
            val cached = cachedAutomationScript?.takeIf { it.id == scriptId }
            val knownRevision = cached?.revision ?: -1L
            val snapshot = ScriptRepository(this)
                .readJavaScriptSnapshotIfChanged(scriptId, knownRevision)
            val currentDocument = snapshot.first ?: cached?.document
                ?: throw IllegalStateException("스크립트 캐시 상태가 올바르지 않습니다.")

            if (snapshot.first == null && cached != null) {
                cacheResult = "hit"
            } else if (snapshot.first != null) {
                cachedAutomationScript = CachedAutomationScript(
                    id = scriptId,
                    revision = snapshot.second,
                    document = currentDocument
                )
            }
            currentDocument
        }
        val elapsedMicros = (SystemClock.elapsedRealtimeNanos() - startedAt) / 1_000L
        Log.i(TAG, "script_cache result=$cacheResult validation_us=$elapsedMicros")
        return document
    }

    override fun onDestroy() {
        executor.shutdownNow()
        synchronized(schedulerLock) {
            conversationQueues.clear()
            activeConversations.clear()
            pendingCount = 0
        }
        super.onDestroy()
    }

    private data class CachedAutomationScript(
        val id: String,
        val revision: Long,
        val document: ScriptDocument
    )

    private data class PendingReply(
        val eventId: String,
        val incoming: String,
        val message: String,
        val action: Notification.Action?,
        val remoteInput: RemoteInput?,
        val receivedAt: Long,
        val queuedAt: Long,
        val room: String,
        val sender: String,
        val isGroup: Boolean
    )

    companion object {
        private const val TAG = "STUDIO_PERF"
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
