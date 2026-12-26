package com.studio.autoreply

import android.os.SystemClock
import android.util.Log
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.Script
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined

/** Event-driven compatibility layer for commonly used MessengerBot API1/API2 calls. */
class MessengerBotCompatRuntime {
    private class EventApi(
        val room: String,
        val message: String,
        val sender: String,
        val isGroup: Boolean,
        val reply: (String) -> Unit
    )

    private var scriptId: String? = null
    private var source: String? = null
    private var scope: Scriptable? = null
    private var compiled: Script? = null
    private val listeners = LinkedHashMap<String, MutableList<org.mozilla.javascript.Function>>()
    private var currentApi: EventApi? = null
    private var commandPrefix: String? = null
    private var commandPrefix: String? = null

    @Synchronized
    fun dispatch(
        id: String,
        scriptSource: String,
        room: String,
        message: String,
        sender: String,
        isGroup: Boolean,
        reply: (String) -> Unit
    ): DispatchResult {
        val started = SystemClock.elapsedRealtimeNanos()
        var cx: RhinoContext? = null
        return try {
            val deadline = System.nanoTime() + MAX_EXECUTION_MS * 1_000_000L
            cx = DeadlineContextFactory(deadline).enterContext()
            cx.optimizationLevel = -1
            cx.instructionObserverThreshold = INSTRUCTION_OBSERVER_THRESHOLD
            cx.setClassShutter { false }

            val changed = scope == null || scriptId != id || source != scriptSource
            if (changed) {
                listeners.clear()
                commandPrefix = null
                val freshScope = cx.initSafeStandardObjects()
                scope = freshScope
                scriptId = id
                source = scriptSource
                installGlobals(cx, freshScope)
                compiled = cx.compileString(scriptSource, id, 1, null)
            }

            val activeScope = scope ?: error("스크립트 실행 영역을 초기화하지 못했습니다.")
            val api = EventApi(room, message, sender, isGroup, reply)
            currentApi = api

            if (changed) compiled?.exec(cx, activeScope)

            val response = ScriptableObject.getProperty(activeScope, "response")
            if (response is org.mozilla.javascript.Function) {
                response.call(
                    cx, activeScope, activeScope,
                    arrayOf(room, message, sender, isGroup, makeReplier(cx, activeScope), cx.newObject(activeScope))
                )
            } else {
                val event = makeEvent(cx, activeScope, api)
                listeners["message"]?.toList().orEmpty().forEach { callback ->
                    callback.call(cx, activeScope, activeScope, arrayOf(event))
                }
                val prefix = commandPrefix
                if (!prefix.isNullOrEmpty() && message.startsWith(prefix)) {
                    val parts = message.removePrefix(prefix).trim()
                        .split(Regex("\\s+")).filter { it.isNotBlank() }
                    if (parts.isNotEmpty()) {
                        ScriptableObject.putProperty(event, "command", parts.first())
                        val commandArgs = cx.newArray(activeScope, parts.drop(1).map { it as Any? }.toTypedArray())
                        ScriptableObject.putProperty(event, "args", commandArgs)
                        listeners["command"]?.toList().orEmpty().forEach { callback ->
                            callback.call(cx, activeScope, activeScope, arrayOf(event))
                        }
                    }
                }
            }

            DispatchResult(true, (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0)
        } catch (error: Exception) {
            DispatchResult(
                false,
                (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0,
                error.message ?: error.javaClass.simpleName
            )
        } finally {
            currentApi = null
            if (cx != null) RhinoContext.exit()
        }
    }

    private fun installGlobals(cx: RhinoContext, target: Scriptable) {
        val bot = cx.newObject(target)
        ScriptableObject.putProperty(bot, "log", fn(target) { args ->
            val value = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            Log.i(TAG, value.take(MAX_LOG_LENGTH))
            Undefined.instance
        })
        ScriptableObject.putProperty(bot, "send", fn(target) { args ->
            val api = currentApi ?: error("메시지 이벤트 외부에서는 Bot.send()를 사용할 수 없습니다.")
            val targetRoom = if (args.size >= 2) RhinoContext.toString(args[0]) else api.room
            val text = if (args.size >= 2) RhinoContext.toString(args[1]) else args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            require(targetRoom == api.room) { "현재 알림에서 답장할 수 있는 대화방은 " + api.room + "뿐입니다." }
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        ScriptableObject.putProperty(target, "Bot", bot)

        val eventConstants = cx.newObject(target)
        ScriptableObject.putProperty(eventConstants, "MESSAGE", "message")
        ScriptableObject.putProperty(eventConstants, "COMMAND", "command")
        ScriptableObject.putProperty(eventConstants, "COMMAND", "command")
        ScriptableObject.putProperty(target, "Event", eventConstants)

        val currentBot = cx.newObject(target)
        val addListener = fn(target) { args ->
            val type = args.firstOrNull()?.let { RhinoContext.toString(it) }?.lowercase().orEmpty()
            val callback = args.getOrNull(1)
            if ((type == "message" || type == "command") && callback is org.mozilla.javascript.Function) {
                val registered = listeners.getOrPut(type) { mutableListOf() }
                if (registered.size < MAX_LISTENERS && registered.none { it === callback }) registered.add(callback)
            }
            Undefined.instance
        }
        ScriptableObject.putProperty(currentBot, "addListener", addListener)
        ScriptableObject.putProperty(currentBot, "on", addListener)
        ScriptableObject.putProperty(currentBot, "setCommandPrefix", fn(target) { args ->
            commandPrefix = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty().take(16)
            Undefined.instance
        })
        ScriptableObject.putProperty(currentBot, "send", fn(target) { args ->
            val api = currentApi ?: error("메시지 이벤트 외부에서는 send()를 사용할 수 없습니다.")
            val targetRoom = if (args.size >= 2) RhinoContext.toString(args[0]) else api.room
            val text = if (args.size >= 2) RhinoContext.toString(args[1]) else args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            require(targetRoom == api.room) { "현재 알림에서 답장할 수 있는 대화방은 " + api.room + "뿐입니다." }
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        val manager = cx.newObject(target)
        ScriptableObject.putProperty(manager, "getCurrentBot", fn(target) { currentBot })
        ScriptableObject.putProperty(target, "BotManager", manager)
    }

    private fun makeReplier(cx: RhinoContext, target: Scriptable): Scriptable {
        val replier = cx.newObject(target)
        ScriptableObject.putProperty(replier, "reply", fn(target) { args ->
            val api = currentApi ?: error("메시지 이벤트 외부에서는 replier.reply()를 사용할 수 없습니다.")
            val text = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        return replier
    }

    private fun makeEvent(cx: RhinoContext, target: Scriptable, api: EventApi): Scriptable {
        val event = cx.newObject(target)
        ScriptableObject.putProperty(event, "room", api.room)
        ScriptableObject.putProperty(event, "content", api.message)
        ScriptableObject.putProperty(event, "message", api.message)
        ScriptableObject.putProperty(event, "sender", api.sender)
        ScriptableObject.putProperty(event, "isGroupChat", api.isGroup)
        ScriptableObject.putProperty(event, "packageName", "com.kakao.talk")
        ScriptableObject.putProperty(event, "isMention", false)
        ScriptableObject.putProperty(event, "getRoom", fn(target) { api.room })
        ScriptableObject.putProperty(event, "getContent", fn(target) { api.message })
        ScriptableObject.putProperty(event, "getSender", fn(target) { api.sender })
        val author = cx.newObject(target)
        ScriptableObject.putProperty(author, "name", api.sender)
        ScriptableObject.putProperty(author, "getName", fn(target) { api.sender })
        ScriptableObject.putProperty(event, "author", author)
        ScriptableObject.putProperty(event, "getAuthor", fn(target) { author })
        ScriptableObject.putProperty(event, "reply", fn(target) { args ->
            val text = args.firstOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        return event
    }

    private fun fn(target: Scriptable, callback: (Array<out Any?>) -> Any?): BaseFunction =
        object : BaseFunction() {
            init {
                parentScope = target
                prototype = ScriptableObject.getFunctionPrototype(target)
            }
            override fun call(cx: RhinoContext, scope: Scriptable, thisObj: Scriptable, args: Array<out Any?>): Any? =
                callback(args)
        }

    private class DeadlineContextFactory(
        private val deadlineNanos: Long
    ) : org.mozilla.javascript.ContextFactory() {
        override fun observeInstructionCount(cx: RhinoContext, instructionCount: Int) {
            if (System.nanoTime() >= deadlineNanos) {
                throw IllegalStateException("MessengerBot 스크립트 실행 시간이 초과되었습니다.")
            }
        }
    }

    data class DispatchResult(val success: Boolean, val durationMillis: Double, val error: String? = null)

    private companion object {
        const val TAG = "STUDIO_BOT"
        const val MAX_LOG_LENGTH = 2_000
        const val MAX_LISTENERS = 64
        const val INSTRUCTION_OBSERVER_THRESHOLD = 5_000
        const val MAX_EXECUTION_MS = 5_000L
    }
}
