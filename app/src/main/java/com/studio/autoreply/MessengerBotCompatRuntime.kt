package com.studio.autoreply

import android.content.Context
import android.os.SystemClock
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.Script
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.util.LinkedHashMap

/**
 * Persistent Rhino compatibility bridge for MessengerBot-style API1/API2 scripts.
 *
 * API1 entry point:
 *   response(room, msg, sender, isGroupChat, replier, imageDB)
 *
 * API2 entry point:
 *   BotManager.getCurrentBot().addListener("message", function(event) {})
 *
 * Messaging is deliberately delegated to the notification action supplied for
 * the current event. Android cannot send arbitrary KakaoTalk messages without
 * an available notification RemoteInput action.
 */
class MessengerBotCompatRuntime(context: Context) {
    private val appContext = context.applicationContext
    private val worker = Worker()

    private class Worker {
        var scriptId: String? = null
        var sourceHash: Int = 0
        var scope: Scriptable? = null
        var compiled: Script? = null
        val listeners = LinkedHashMap<String, MutableList<Any>>()
        var currentApi: EventApi? = null
    }

    private class EventApi(
        val room: String,
        val message: String,
        val sender: String,
        val isGroup: Boolean,
        val conversationId: String,
        val reply: (String) -> Unit
    )

    @Synchronized\n    fun dispatch(
        scriptId: String,
        source: String,
        room: String,
        message: String,
        sender: String,
        isGroup: Boolean,
        conversationId: String,
        reply: (String) -> Unit
    ): DispatchResult {
        val started = SystemClock.elapsedRealtimeNanos()
        val cancelled = AtomicBoolean(false)
        var cx: RhinoContext? = null
        return try {
            val state = worker
            cx = RhinoContext.enter()
            cx.optimizationLevel = -1
            cx.instructionObserverThreshold = 5_000
            cx.setClassShutter { false }

            val hash = source.hashCode()
            if (state.scope == null || state.scriptId != scriptId || state.sourceHash != hash) {
                state.listeners.clear()
                state.currentApi = null
                val scope = cx.initSafeStandardObjects()
                state.scope = scope
                state.scriptId = scriptId
                state.sourceHash = hash
                installGlobals(cx, scope, state)
                state.compiled = cx.compileString(source, scriptId, 1, null)
                state.compiled!!.exec(cx, scope)
            }

            val scope = state.scope!!
            val api = EventApi(room, message, sender, isGroup, conversationId, reply)
            state.currentApi = api

            val response = ScriptableObject.getProperty(scope, "response")
            if (response is org.mozilla.javascript.Function) {
                response.call(
                    cx, scope, scope,
                    arrayOf(
                        room, message, sender, isGroup,
                        makeReplier(cx, scope, api),
                        makeImageDb(cx, scope)
                    )
                )
            }

            val listeners = state.listeners["message"]?.toList().orEmpty()
            if (listeners.isNotEmpty()) {
                val event = makeEvent(cx, scope, api)
                listeners.forEach { listener ->
                    if (listener is org.mozilla.javascript.Function) {
                        listener.call(cx, scope, scope, arrayOf(event))
                    }
                }
            }

            DispatchResult(true, (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0)
        } catch (error: Throwable) {
            DispatchResult(
                false,
                (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0,
                error.message ?: error.javaClass.simpleName
            )
        } finally {
            worker.currentApi = null
            if (cx != null) RhinoContext.exit()
        }
    }

    private fun installGlobals(cx: RhinoContext, scope: Scriptable, state: Worker) {
        val bot = cx.newObject(scope)
        ScriptableObject.putProperty(bot, "log", fn { args ->
            val value = args.getOrNull(0)?.let { RhinoContext.toString(it) }.orEmpty()
            StudioConsole.info(value)
            Undefined.instance
        })
        ScriptableObject.putProperty(bot, "send", fn { args ->
            val api = state.currentApi
            val text = args.lastOrNull()?.let { RhinoContext.toString(it) }.orEmpty()
            if (api != null && text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        ScriptableObject.putProperty(scope, "Bot", bot)

        val eventConstants = cx.newObject(scope)
        ScriptableObject.putProperty(eventConstants, "MESSAGE", "message")
        ScriptableObject.putProperty(scope, "Event", eventConstants)

        val currentBot = cx.newObject(scope)
        ScriptableObject.putProperty(currentBot, "addListener", fn { args ->
            val type = args.getOrNull(0)?.let { RhinoContext.toString(it) }?.lowercase().orEmpty()
            val callback = args.getOrNull(1)
            if (type == "message" && callback is org.mozilla.javascript.Function) {
                state.listeners.getOrPut("message") { mutableListOf() }.add(callback)
            }
            Undefined.instance
        })
        val manager = cx.newObject(scope)
        ScriptableObject.putProperty(manager, "getCurrentBot", fn { currentBot })
        ScriptableObject.putProperty(scope, "BotManager", manager)
    }

    private fun makeReplier(cx: RhinoContext, scope: Scriptable, api: EventApi): Scriptable {
        val replier = cx.newObject(scope)
        ScriptableObject.putProperty(replier, "reply", fn { args ->
            val text = args.getOrNull(0)?.let { RhinoContext.toString(it) }.orEmpty()
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        return replier
    }

    private fun makeImageDb(cx: RhinoContext, scope: Scriptable): Scriptable =
        cx.newObject(scope)

    private fun makeEvent(cx: RhinoContext, scope: Scriptable, api: EventApi): Scriptable {
        val event = cx.newObject(scope)
        ScriptableObject.putProperty(event, "room", api.room)
        ScriptableObject.putProperty(event, "content", api.message)
        ScriptableObject.putProperty(event, "message", api.message)
        ScriptableObject.putProperty(event, "sender", api.sender)
        ScriptableObject.putProperty(event, "isGroupChat", api.isGroup)
        ScriptableObject.putProperty(event, "conversationId", api.conversationId)
        ScriptableObject.putProperty(event, "getRoom", fn { api.room })
        ScriptableObject.putProperty(event, "getContent", fn { api.message })
        ScriptableObject.putProperty(event, "getSender", fn { api.sender })
        ScriptableObject.putProperty(event, "isGroupChat", fn { api.isGroup })
        val author = cx.newObject(scope)
        ScriptableObject.putProperty(author, "name", api.sender)
        ScriptableObject.putProperty(author, "getName", fn { api.sender })
        ScriptableObject.putProperty(event, "author", author)
        ScriptableObject.putProperty(event, "getAuthor", fn { author })
        ScriptableObject.putProperty(event, "reply", fn { args ->
            val text = args.getOrNull(0)?.let { RhinoContext.toString(it) }.orEmpty()
            if (text.isNotBlank()) api.reply(text)
            Undefined.instance
        })
        return event
    }

    private fun fn(callback: (Array<out Any?>) -> Any?): BaseFunction =
        object : BaseFunction() {
            override fun call(
                cx: RhinoContext,
                scope: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>
            ): Any? = callback(args)
        }

    data class DispatchResult(
        val success: Boolean,
        val durationMillis: Double,
        val error: String? = null
    )
}
