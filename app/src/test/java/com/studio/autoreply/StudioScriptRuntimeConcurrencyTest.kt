package com.studio.autoreply

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioScriptRuntimeConcurrencyTest {
    @Test
    fun dispatchDurationIncludesTimeWaitingForSharedRuntimeLock() {
        val clockCalls = AtomicInteger(0)
        val secondDispatchStarted = CountDownLatch(1)
        val runtime = StudioScriptRuntime {
            if (clockCalls.incrementAndGet() == 2) {
                secondDispatchStarted.countDown()
            }
            System.nanoTime()
        }
        val firstCallbackEntered = CountDownLatch(1)
        val releaseFirstCallback = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val source = """
            Studio.on("message", function(event) {
                event.reply("ok");
            });
        """.trimIndent()

        try {
            val first = executor.submit<StudioScriptRuntime.DispatchResult> {
                runtime.dispatch(
                    id = "shared-runtime",
                    scriptSource = source,
                    room = "room-a",
                    message = "first",
                    sender = "sender-a",
                    isGroup = true
                ) {
                    firstCallbackEntered.countDown()
                    check(releaseFirstCallback.await(5, TimeUnit.SECONDS))
                }
            }

            assertTrue(firstCallbackEntered.await(5, TimeUnit.SECONDS))

            val second = executor.submit<StudioScriptRuntime.DispatchResult> {
                runtime.dispatch(
                    id = "shared-runtime",
                    scriptSource = source,
                    room = "room-b",
                    message = "second",
                    sender = "sender-b",
                    isGroup = true
                ) {}
            }

            assertTrue(secondDispatchStarted.await(5, TimeUnit.SECONDS))
            Thread.sleep(100)
            releaseFirstCallback.countDown()

            val firstResult = first.get(5, TimeUnit.SECONDS)
            val secondResult = second.get(5, TimeUnit.SECONDS)

            assertTrue("First dispatch failed: ${firstResult.error}", firstResult.success)
            assertTrue("Second dispatch failed: ${secondResult.error}", secondResult.success)
            assertTrue(
                "Lock wait was not included in duration: ${secondResult.durationMillis}ms",
                secondResult.durationMillis >= 80.0
            )
        } finally {
            releaseFirstCallback.countDown()
            executor.shutdownNow()
        }
    }
}
