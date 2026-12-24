package com.studio.autoreply

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Script
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Warm, thread-confined Rhino runtime.
 *
 * A worker keeps its safe global scope and compiled scripts between events.
 * Context instances are entered only while executing; they are never shared
 * between threads. This removes repeated standard-object initialization and
 * compilation from the hot path.
 */
class RhinoJavaScriptRuntime : ScriptRuntime {
    override val language = ScriptLanguage.JAVASCRIPT

    private data class Guard(
        val startedAtNanos: Long,
        val timeoutMillis: Long,
        val cancelled: AtomicBoolean
    )

    private data class CachedScript(val sourceHash: Int, val script: Script)

    private class Worker {
        var scope: Scriptable? = null
        val scripts = object : LinkedHashMap<String, CachedScript>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedScript>?): Boolean =
                size > MAX_CACHED_SCRIPTS
        }
    }

    private val workerLocal = ThreadLocal.withInitial { Worker() }
    private val guardLocal = ThreadLocal<Guard>()

    private val contextFactory = object : ContextFactory() {
        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val guard = guardLocal.get() ?: return
            if (guard.cancelled.get()) throw ScriptCancelledException()
            val elapsed = (System.nanoTime() - guard.startedAtNanos) / 1_000_000L
            if (elapsed > guard.timeoutMillis) throw ScriptTimeoutException()
        }
    }

    override fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult {
        val started = System.nanoTime()
        val guard = Guard(started, request.timeoutMillis, cancelled)
        var context: Context? = null
        return try {
            guardLocal.set(guard)
            context = contextFactory.enterContext()
            context.optimizationLevel = -1
            context.instructionObserverThreshold = INSTRUCTION_OBSERVER_THRESHOLD

            val worker = workerLocal.get()
            var scope = worker.scope
            if (scope == null) {
                context.setClassShutter(ClassShutter { false })
                scope = context.initSafeStandardObjects()
                worker.scope = scope
            }

            installApi(context, scope, api)
            val sourceHash = request.source.hashCode()
            val cached = worker.scripts[request.scriptId]
            val compiled = if (cached != null && cached.sourceHash == sourceHash) {
                cached.script
            } else {
                context.compileString(request.source, request.scriptId, 1, null).also {
                    worker.scripts[request.scriptId] = CachedScript(sourceHash, it)
                }
            }
            val result = compiled.exec(context, scope)
            ScriptExecutionResult(
                success = true,
                output = Context.toString(result).take(MAX_OUTPUT_CHARS),
                durationMillis = (System.nanoTime() - started) / 1_000_000L
            )
        } catch (error: Throwable) {
            ScriptExecutionResult(
                success = false,
                error = (error.message ?: error.javaClass.simpleName).take(MAX_OUTPUT_CHARS),
                durationMillis = (System.nanoTime() - started) / 1_000_000L
            )
        } finally {
            guardLocal.remove()
            if (context != null) Context.exit()
        }
    }

    private fun installApi(context: Context, scope: Scriptable, api: StudioBotApi) {
        val bot = context.newObject(scope)
        ScriptableObject.putProperty(bot, "log", function { args ->
            api.log(args.getOrNull(0)?.let { Context.toString(it) }.orEmpty())
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(bot, "getValue", function { args ->
            api.getValue(args.getOrNull(0)?.let { Context.toString(it) }.orEmpty())
                ?.let { Context.javaToJS(it, scope) }
                ?: org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(bot, "putValue", function { args ->
            api.putValue(
                args.getOrNull(0)?.let { Context.toString(it) }.orEmpty(),
                args.getOrNull(1)?.let { Context.toString(it) }.orEmpty()
            )
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(scope, "Bot", bot)
    }

    private fun function(callback: (Array<out Any?>) -> Any?): BaseFunction =
        object : BaseFunction() {
            override fun call(
                cx: Context,
                scopeArg: Scriptable,
                thisObj: Scriptable,
                args: Array<out Any?>
            ): Any? = callback(args)
        }

    companion object {
        private const val MAX_OUTPUT_CHARS = 8_000
        private const val MAX_CACHED_SCRIPTS = 64
        private const val INSTRUCTION_OBSERVER_THRESHOLD = 5_000
    }
}

class ScriptCancelledException : RuntimeException("스크립트 실행이 취소되었습니다.")
class ScriptTimeoutException : RuntimeException("스크립트 실행 시간이 제한을 초과했습니다.")
