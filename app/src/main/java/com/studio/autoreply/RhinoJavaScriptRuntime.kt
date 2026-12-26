package com.studio.autoreply

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextAction
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.NativeObject
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Embedded JavaScript runtime.
 *
 * Safe standard objects are used and Java class access is denied. Instruction
 * observation enforces both cooperative cancellation and a hard execution deadline.
 */
class RhinoJavaScriptRuntime : ScriptRuntime {
    override val language: ScriptLanguage = ScriptLanguage.JAVASCRIPT

    override fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult {
        val output = StringBuilder()
        val deadlineNanos = System.nanoTime() +
            request.timeoutMillis.coerceIn(100L, 60_000L) * 1_000_000L

        return try {
            val factory = DeadlineContextFactory(deadlineNanos, cancelled)
            factory.call(object : ContextAction<ScriptExecutionResult> {
                override fun run(cx: Context): ScriptExecutionResult {
                    cx.languageVersion = Context.VERSION_1_8
                    cx.optimizationLevel = -1
                    cx.instructionObserverThreshold = 1_000
                    cx.classShutter = object : ClassShutter {
                        override fun visibleToScripts(fullClassName: String): Boolean = false
                    }

                    val scope = cx.initSafeStandardObjects()
                    installHostApi(scope, api, output)
                    val result = cx.evaluateString(
                        scope,
                        request.source,
                        request.scriptId,
                        1,
                        null
                    )
                    val returned = if (result == org.mozilla.javascript.Undefined.instance) {
                        ""
                    } else {
                        Context.toString(result)
                    }
                    val logs = output.toString()
                    ScriptExecutionResult(
                        success = true,
                        output = listOf(logs, returned).filter { it.isNotBlank() }
                            .joinToString("\n").take(MAX_OUTPUT_CHARS)
                    )
                }
            })
        } catch (error: CancellationException) {
            ScriptExecutionResult(false, output.toString().take(MAX_OUTPUT_CHARS), "실행이 취소되었습니다.")
        } catch (error: ScriptDeadlineExceeded) {
            ScriptExecutionResult(false, output.toString().take(MAX_OUTPUT_CHARS), "실행 시간이 초과되었습니다.")
        } catch (error: Exception) {
            ScriptExecutionResult(
                success = false,
                output = output.toString().take(MAX_OUTPUT_CHARS),
                error = (error.message ?: error.javaClass.simpleName).take(MAX_ERROR_CHARS)
            )
        }
    }

    private fun installHostApi(
        scope: Scriptable,
        api: StudioBotApi,
        output: StringBuilder
    ) {
        val console = NativeObject()
        console.parentScope = scope
        console.prototype = ScriptableObject.getObjectPrototype(scope)
        ScriptableObject.putProperty(console, "log", function(scope) { args ->
            val line = args.joinToString(" ") { Context.toString(it) }
            synchronized(output) {
                if (output.length < MAX_OUTPUT_CHARS) {
                    if (output.isNotEmpty()) output.append('\n')
                    output.append(line.take(MAX_OUTPUT_CHARS - output.length))
                }
            }
            api.log(line.take(MAX_OUTPUT_CHARS))
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(scope, "console", console)

        val studio = NativeObject()
        studio.parentScope = scope
        studio.prototype = ScriptableObject.getObjectPrototype(scope)
        ScriptableObject.putProperty(studio, "log", function(scope) { args ->
            val line = args.joinToString(" ") { Context.toString(it) }
            api.log(line.take(MAX_OUTPUT_CHARS))
            synchronized(output) {
                if (output.length < MAX_OUTPUT_CHARS) {
                    if (output.isNotEmpty()) output.append('\n')
                    output.append(line.take(MAX_OUTPUT_CHARS - output.length))
                }
            }
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(studio, "getValue", function(scope) { args ->
            val key = args.firstOrNull()?.let { Context.toString(it) } ?: ""
            api.getValue(key)?.let { Context.javaToJS(it, scope) }
                ?: org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(studio, "putValue", function(scope) { args ->
            require(args.size >= 2) { "studio.putValue(key, value)가 필요합니다." }
            api.putValue(Context.toString(args[0]), Context.toString(args[1]))
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(studio, "reply", function(scope) { args ->
            require(args.size >= 2) { "studio.reply(conversationId, message)가 필요합니다." }
            api.reply(Context.toString(args[0]), Context.toString(args[1]))
            org.mozilla.javascript.Undefined.instance
        })
        ScriptableObject.putProperty(scope, "studio", studio)
    }

    private fun function(
        scope: Scriptable,
        action: (Array<out Any?>) -> Any?
    ): BaseFunction = object : BaseFunction() {
        init {
            parentScope = scope
            prototype = ScriptableObject.getFunctionPrototype(scope)
        }

        override fun call(
            cx: Context,
            scope: Scriptable,
            thisObj: Scriptable,
            args: Array<out Any?>
        ): Any? = action(args)
    }

    private class DeadlineContextFactory(
        private val deadlineNanos: Long,
        private val cancelled: AtomicBoolean
    ) : ContextFactory() {
        override fun observeInstructionCount(
            cx: Context,
            scope: Scriptable,
            instructionCount: Int
        ) {
            if (cancelled.get()) throw CancellationException()
            if (System.nanoTime() >= deadlineNanos) throw ScriptDeadlineExceeded()
        }
    }

    private class ScriptDeadlineExceeded : RuntimeException()

    private companion object {
        const val MAX_OUTPUT_CHARS = 8_000
        const val MAX_ERROR_CHARS = 1_000
    }
}
