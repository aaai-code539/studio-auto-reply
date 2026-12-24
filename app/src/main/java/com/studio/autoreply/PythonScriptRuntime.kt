package com.studio.autoreply

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.util.concurrent.atomic.AtomicBoolean

/** Embedded CPython runtime powered by Chaquopy. Scripts are trusted local code, not sandboxed. */
class PythonScriptRuntime(context: Context) : ScriptRuntime {
    private val appContext = context.applicationContext
    override val language = ScriptLanguage.PYTHON

    override fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult {
        val started = System.nanoTime()
        if (request.source.length > MAX_SOURCE_CHARS) {
            return ScriptExecutionResult(false, error = "Python 스크립트가 너무 큽니다.")
        }
        if (cancelled.get()) {
            return ScriptExecutionResult(false, error = "실행이 취소되었습니다.")
        }

        return try {
            synchronized(START_LOCK) {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(appContext))
                }
            }
            val module = Python.getInstance().getModule("studio_runner")
            val response = module.callAttr(
                "execute",
                request.source,
                request.scriptId,
                api,
                cancelled,
                request.timeoutMillis
            ).toString().take(MAX_OUTPUT_CHARS + 16)

            val elapsed = (System.nanoTime() - started) / 1_000_000L
            when {
                response.startsWith("OK\n") -> ScriptExecutionResult(
                    success = true,
                    output = response.removePrefix("OK\n").take(MAX_OUTPUT_CHARS),
                    durationMillis = elapsed
                )
                response.startsWith("ERROR\n") -> ScriptExecutionResult(
                    success = false,
                    error = response.removePrefix("ERROR\n").take(MAX_OUTPUT_CHARS),
                    durationMillis = elapsed
                )
                else -> ScriptExecutionResult(
                    success = false,
                    error = response.take(MAX_OUTPUT_CHARS),
                    durationMillis = elapsed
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

    companion object {
        private val START_LOCK = Any()
        private const val MAX_SOURCE_CHARS = 128_000
        private const val MAX_OUTPUT_CHARS = 8_000
    }
}
