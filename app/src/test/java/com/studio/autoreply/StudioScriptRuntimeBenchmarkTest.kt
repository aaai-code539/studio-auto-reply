package com.studio.autoreply

import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Warm-path benchmark for the actual STUDIO event API Rhino dispatcher.
 * This measures dispatch + event construction + user callback, not Android
 * notification delivery or KakaoTalk network submission.
 */
class StudioScriptRuntimeBenchmarkTest {
    @Test
    fun measureWarmMessageDispatchLatency() {
        val runtime = StudioScriptRuntime { System.nanoTime() }
        val replyCount = AtomicInteger(0)
        val script = """
            Studio.on("message", function(msg) {
                var total = 0;
                for (var i = 0; i < 8; i++) {
                    total += i;
                }
            });
        """.trimIndent()

        fun dispatch(index: Int): StudioScriptRuntime.DispatchResult =
            runtime.dispatch(
                id = "benchmark-script",
                scriptSource = script,
                room = "benchmark-room",
                message = "message-$index",
                sender = "benchmark-user",
                isGroup = false,
                reply = { replyCount.incrementAndGet() }
            )

        val cold = dispatch(-1)
        assertTrue("Cold compile/first dispatch failed: ${cold.error}", cold.success)

        repeat(WARMUP_ITERATIONS) { index ->
            val result = dispatch(index)
            assertTrue("Warm-up dispatch failed: ${result.error}", result.success)
        }

        val samples = DoubleArray(MEASURED_ITERATIONS) { index ->
            val result = dispatch(index + WARMUP_ITERATIONS)
            assertTrue("Measured dispatch failed: ${result.error}", result.success)
            result.durationMillis
        }.sortedArray()

        val p50 = percentile(samples, 0.50)
        val p95 = percentile(samples, 0.95)
        val p99 = percentile(samples, 0.99)
        val targetMet = p95 <= TARGET_MILLIS

        println(
            "STUDIO_BENCHMARK " +
                "cold_ms=${"%.3f".format(cold.durationMillis)} " +
                "warm_samples=${samples.size} " +
                "p50_ms=${"%.3f".format(p50)} " +
                "p95_ms=${"%.3f".format(p95)} " +
                "p99_ms=${"%.3f".format(p99)} " +
                "target_p95_ms=${TARGET_MILLIS} " +
                "target_met=$targetMet"
        )
        assertTrue("Benchmark should execute the requested sample count", samples.size == MEASURED_ITERATIONS)
        assertTrue(
            "Warm dispatch p95 exceeded \$TARGET_MILLIS ms: p95=\$p95 ms",
            targetMet
        )
    }

    private fun percentile(sorted: DoubleArray, fraction: Double): Double {
        val index = ((sorted.size - 1) * fraction).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private companion object {
        const val WARMUP_ITERATIONS = 50
        const val MEASURED_ITERATIONS = 500
        const val TARGET_MILLIS = 10.0
    }
}
