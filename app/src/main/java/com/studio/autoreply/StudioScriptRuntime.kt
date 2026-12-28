package com.studio.autoreply

import android.os.SystemClock
import android.util.Log
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.Script
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined

/** STUDIO-owned event API runtime. Platform-specific input/output stays outside this class. */
class StudioScriptRuntime(
    private val clockNanos: () -> Long = { SystemClock.elapsedRealtimeNanos() }
) {
    private data class MessageEvent(
        val room: String,
        val content: String,
        val sender: String,
        val isGroup: Boolean,
        val reply: (String) -> Unit,
        var active: Boolean = true
    )

    private var scriptId: String? = null
    private var source: String? = null
    private var scope: Scriptable? = null
    private var compiled: Script? = null
    private val listeners = LinkedHashMap<String, MutableList<org.mozilla.javascript.Function>>()
    private var commandPrefix: String? = null
    private val dispatchLock = Any()

    fun dispatch(
        id: String, scriptSource: String, room: String, message: String,
        sender: String, isGroup: Boolean, reply: (String) -> Unit
    ): DispatchResult {
        val started = clockNanos()
        return synchronized(dispatchLock) {
            dispatchLocked(id, scriptSource, room, message, sender, isGroup, reply, started)
        }
    }

    private fun dispatchLocked(
        id: String, scriptSource: String, room: String, message: String,
        sender: String, isGroup: Boolean, reply: (String) -> Unit, started: Long
    ): DispatchResult {
        var cx: RhinoContext? = null
        var activeEvent: MessageEvent? = null
        return try {
            val deadline = System.nanoTime() + MAX_EXECUTION_MS * 1_000_000L
            cx = DeadlineContextFactory(deadline).enterContext()
            cx.optimizationLevel = -1
            cx.instructionObserverThreshold = INSTRUCTION_OBSERVER_THRESHOLD
            cx.setClassShutter { false }

            val changed = scope == null || scriptId != id || source != scriptSource
            if (changed) {
                // Build and execute a new script in isolated state. Commit it only after
                // top-level initialization succeeds, so syntax/runtime errors are retryable.
                val stagedListeners =
                    LinkedHashMap<String, MutableList<org.mozilla.javascript.Function>>()
                var stagedCommandPrefix: String? = null
                val freshScope = cx.initSafeStandardObjects()
                installApi(
                    cx = cx,
                    target = freshScope,
                    registeredListeners = stagedListeners,
                    setPrefix = { value -> stagedCommandPrefix = value }
                )
                val freshCompiled = cx.compileString(scriptSource, id, 1, null)
                freshCompiled.exec(cx, freshScope)

                scope = freshScope
                scriptId = id
                source = scriptSource
                compiled = freshCompiled
                listeners.clear()
                listeners.putAll(stagedListeners)
                commandPrefix = stagedCommandPrefix
            }

            val activeScope = scope ?: error("스크립트 실행 영역을 초기화하지 못했습니다.")
            val event = MessageEvent(room, message, sender, isGroup, reply)
            activeEvent = event

            val messageEvent = makeEvent(cx, activeScope, event)
            listeners["message"]?.toList().orEmpty().forEach { callback ->
                callback.call(cx, activeScope, activeScope, arrayOf(messageEvent))
            }

            val prefix = commandPrefix
            if (!prefix.isNullOrEmpty() && message.startsWith(prefix)) {
                val parts = message.removePrefix(prefix).trim()
                    .split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.isNotEmpty()) {
                    ScriptableObject.putProperty(messageEvent, "command", parts.first())
                    ScriptableObject.putProperty(
                        messageEvent,
                        "args",
                        cx.newArray(activeScope, parts.drop(1).map { it as Any? }.toTypedArray())
                    )
                    listeners["command"]?.toList().orEmpty().forEach { callback ->
                        callback.call(cx, activeScope, activeScope, arrayOf(messageEvent))
                    }
                }
            }
            DispatchResult(true, (clockNanos() - started) / 1_000_000.0)
        } catch (error: Exception) {
            DispatchResult(
                false,
                (clockNanos() - started) / 1_000_000.0,
                error.message ?: error.javaClass.simpleName
            )
        } finally {
            activeEvent?.active = false
            if (cx != null) RhinoContext.exit()
        }
    }

    private fun installApi(
        cx: RhinoContext,
        target: Scriptable,
        registeredListeners: MutableMap<String, MutableList<org.mozilla.javascript.Function>>,
        setPrefix: (String?) -> Unit
    ) {
        val api = cx.newObject(target)
        ScriptableObject.putProperty(api, "on", fn(target) { args ->
            val type = args.firstOrNull()?.let { RhinoContext.toString(it) }?.lowercase().orEmpty()
            val callback = args.getOrNull(1)
            if ((type == "message" || type == "command") &&
                callback is org.mozilla.javascript.Function
            ) {
                val registered = registeredListeners.getOrPut(type) { mutableListOf() }
                if (registered.size < MAX_LISTENERS && registered.none { it === callback }) {
                    registered.add(callback)
                }
            }
            Undefined.instance
        })
        ScriptableObject.putProperty(api, "log", fn(target) { args ->
            val value = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            Log.i(TAG, value.take(MAX_LOG_LENGTH))
            Undefined.instance
        })
        ScriptableObject.putProperty(api, "setCommandPrefix", fn(target) { args ->
            setPrefix(args.firstOrNull()?.let { RhinoContext.toString(it) }?.take(MAX_PREFIX_LENGTH))
            Undefined.instance
        })
        ScriptableObject.putProperty(target, "Studio", api)
    }

    private fun makeEvent(cx: RhinoContext, target: Scriptable, event: MessageEvent): Scriptable {
        val value = cx.newObject(target)
        ScriptableObject.putProperty(value, "room", event.room)
        ScriptableObject.putProperty(value, "content", event.content)
        ScriptableObject.putProperty(value, "sender", event.sender)
        ScriptableObject.putProperty(value, "isGroup", event.isGroup)
        ScriptableObject.putProperty(value, "reply", fn(target) { args ->
            val text = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            if (text.isNotBlank()) {
                check(event.active) { "이벤트 처리가 끝나 더 이상 답장할 수 없습니다." }
                event.reply(text.take(MAX_REPLY_LENGTH))
            }
            Undefined.instance
        })
        return value
    }

    private fun fn(target: Scriptable, callback: (Array<out Any?>) -> Any?): BaseFunction =
        object : BaseFunction() {
            init {
                parentScope = target
                prototype = ScriptableObject.getFunctionPrototype(target)
            }

            override fun call(
                cx: RhinoContext,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>
            ): Any? = callback(args)
        }

    private class DeadlineContextFactory(
        private val deadlineNanos: Long
    ) : org.mozilla.javascript.ContextFactory() {
        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            if (System.nanoTime() >= deadlineNanos) {
                throw IllegalStateException("STUDIO 스크립트 실행 시간이 초과되었습니다.")
            }
        }
    }

    data class DispatchResult(
        val success: Boolean,
        val durationMillis: Double,
        val error: String? = null
    )

    private companion object {
        const val TAG = "STUDIO_SCRIPT"
        const val MAX_LOG_LENGTH = 2_000
        const val MAX_REPLY_LENGTH = 2_000
        const val MAX_PREFIX_LENGTH = 16
        const val MAX_LISTENERS = 64
        const val INSTRUCTION_OBSERVER_THRESHOLD = 5_000
        const val MAX_EXECUTION_MS = 5_000L
    }
}
