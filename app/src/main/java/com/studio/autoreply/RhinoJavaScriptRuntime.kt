package com.studio.autoreply

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.concurrent.atomic.AtomicBoolean

/** JavaScript ES6-capable runtime using Rhino in interpreted mode for Android compatibility. */
class RhinoJavaScriptRuntime(
    private val apiFactory: () -> StudioBotApi
) : ScriptRuntime {
    override val language = ScriptLanguage.JAVASCRIPT

    override fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult {
        val started = System.nanoTime()
        val context = Context.enter()
        return try {
            context.optimizationLevel = -1
            context.instructionObserverThreshold = 10_000
            context.setClassShutter { false }
            context.setInstructionObserver {
                if (cancelled.get()) throw ScriptCancelledException()
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                if (elapsed > request.timeoutMillis) throw ScriptTimeoutException()
            }

            val scope = context.initSafeStandardObjects()
            installApi(context, scope, api)
            val result = context.evaluateString(
                scope,
                request.source,
                request.scriptId,
                1,
                null
            )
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
            Context.exit()
        }
    }

    private fun installApi(context: Context, scope: Scriptable, api: StudioBotApi) {
        val bot = context.newObject(scope)
        bot.put("log", bot, function(scope) { args ->
            api.log(args.getOrNull(0)?.let(Context::toString).orEmpty())
            org.mozilla.javascript.Undefined.instance
        })
        bot.put("getValue", bot, function(scope) { args ->
            api.getValue(args.getOrNull(0)?.let(Context::toString).orEmpty())
                ?.let { Context.javaToJS(it, scope) }
                ?: org.mozilla.javascript.Undefined.instance
        })
        bot.put("putValue", bot, function(scope) { args ->
            api.putValue(
                args.getOrNull(0)?.let(Context::toString).orEmpty(),
                args.getOrNull(1)?.let(Context::toString).orEmpty()
            )
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(scope, "Bot", bot)
    }

    private fun function(
        scope: Scriptable,
        callback: (Array<out Any?>) -> Any?
    ): BaseFunction = object : BaseFunction() {
        override fun call(
            cx: Context,
            scopeArg: Scriptable,
            thisObj: Scriptable,
            args: Array<out Any?>
        ): Any? = callback(args)
    }

    companion object {
        private const val MAX_OUTPUT_CHARS = 8_000
    }
}

class ScriptCancelledException : RuntimeException("스크립트 실행이 취소되었습니다.")
class ScriptTimeoutException : RuntimeException("스크립트 실행 시간이 제한을 초과했습니다.")
