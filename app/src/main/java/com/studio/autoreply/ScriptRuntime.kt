package com.studio.autoreply

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/** Adapter contract for isolated, language-specific script engines. */
interface ScriptRuntime {
    val language: ScriptLanguage
    fun execute(
        request: ScriptExecutionRequest,
        api: StudioBotApi,
        cancelled: AtomicBoolean
    ): ScriptExecutionResult
}

data class ScriptExecutionRequest(
    val scriptId: String,
    val source: String,
    val timeoutMillis: Long = 15_000L
)

data class ScriptExecutionResult(
    val success: Boolean,
    val output: String = "",
    val error: String? = null,
    val durationMillis: Long = 0L
)

/** Only explicitly granted capabilities are exposed to scripts. */
interface StudioBotApi {
    fun log(message: String)
    fun reply(conversationId: String, message: String)
    fun getValue(key: String): String?
    fun putValue(key: String, value: String)
    fun httpGet(url: String): String
    fun httpPost(url: String, jsonBody: String): String
}

class ScriptRuntimeRegistry {
    private val runtimes = ConcurrentHashMap<ScriptLanguage, ScriptRuntime>()

    fun register(runtime: ScriptRuntime) {
        runtimes[runtime.language] = runtime
    }

    fun unregister(language: ScriptLanguage) {
        runtimes.remove(language)
    }

    fun runtimeFor(language: ScriptLanguage): ScriptRuntime? = runtimes[language]
    fun executableLanguages(): Set<ScriptLanguage> = runtimes.keys.toSet()
}

class ScriptExecutionManager(
    private val registry: ScriptRuntimeRegistry,
    private val api: StudioBotApi,
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)
) {
    private val active = ConcurrentHashMap<String, AtomicBoolean>()

    fun execute(
        document: ScriptDocument,
        timeoutMillis: Long = 15_000L
    ): Future<ScriptExecutionResult> {
        val runtime = registry.runtimeFor(document.language)
            ?: throw UnsupportedOperationException(
                "${document.language.displayName} 실행 엔진이 아직 설치되지 않았습니다."
            )
        val cancelled = AtomicBoolean(false)
        active.put(document.id, cancelled)
        return executor.submit<ScriptExecutionResult> {
            val started = System.nanoTime()
            try {
                val request = ScriptExecutionRequest(
                    document.id, document.content, timeoutMillis
                )
                val result = runtime.execute(request, api, cancelled)
                result.copy(durationMillis = (System.nanoTime() - started) / 1_000_000L)
            } finally {
                active.remove(document.id)
            }
        }
    }

    fun cancel(scriptId: String): Boolean {
        val flag = active[scriptId] ?: return false
        flag.set(true)
        return true
    }

    fun shutdown() {
        active.values.forEach { it.set(true) }
        executor.shutdownNow()
    }
}
