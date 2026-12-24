package com.studio.autoreply

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.util.concurrent.atomic.AtomicBoolean

/** JavaScript runtime using Rhino interpreted mode for Android compatibility. */
class RhinoJavaScriptRuntime : ScriptRuntime {
    override val language = ScriptLanguage.JAVASCRIPT

    override fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult {
        val started = System.nanoTime()
        val factory = object : ContextFactory() {
            override fun observeInstructionCount(cx: Context, instructionCount: Int) {
                if (cancelled.get()) throw ScriptCancelledException()
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                if (elapsed > request.timeoutMillis) throw ScriptTimeoutException()
            }
        }
        return try {
            factory.call { context ->
                context.optimizationLevel = -1
                context.instructionObserverThreshold = 10_000
                context.setClassShutter(ClassShutter { false })
                val scope = context.initSafeStandardObjects()
                installApi(context, scope, api)
                val result = context.evaluateString(
                    scope, request.source, request.scriptId, 1, null
                )
                ScriptExecutionResult(
                    success = true,
                    output = Context.toString(result).take(MAX_OUTPUT_CHARS),
                    durationMillis = (System.nanoTime() - started) / 1_000_000L
                )
            }
        } catch (error: Throwable) {
            ScriptExecutionResult(
                success = false,
                error = (error.message ?: error.javaClass.simpleName).take(MAX_OUTPUT_CHARS),
                durationMillis = (System.nanoTime() - started) / 1_000_000L
            )
        }
    }

    private fun installApi(context: Context, scope: Scriptable, api: StudioBotApi) {
        val bot = context.newObject(scope)
        ScriptableObject.putProperty(bot, "log", function(scope) { args ->
            api.log(args.getOrNull(0)?.let { Context.toString(it) }.orEmpty())
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(bot, "getValue", function(scope) { args ->
            api.getValue(args.getOrNull(0)?.let { Context.toString(it) }.orEmpty())
                ?.let { Context.javaToJS(it, scope) }
                ?: org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(bot, "putValue", function(scope) { args ->
            api.putValue(
                args.getOrNull(0)?.let { Context.toString(it) }.orEmpty(),
                args.getOrNull(1)?.let { Context.toString(it) }.orEmpty()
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
