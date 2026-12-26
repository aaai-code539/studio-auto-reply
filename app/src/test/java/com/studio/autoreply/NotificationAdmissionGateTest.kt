package com.studio.autoreply

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAdmissionGateTest {
    private fun newGate(maxEntries: Int = 500) =
        NotificationAdmissionGate(
            dedupeWindowMs = 45_000L,
            retentionMs = 600_000L,
            maxEntries = maxEntries
        )

    @Test
    fun rejectedQueueDoesNotReserveDuplicateKey() {
        val gate = newGate()

        val rejected = gate.admit("same", 1_000L) { false }
        val accepted = gate.admit("same", 1_001L) { true }

        assertEquals(AdmissionResult.QUEUE_FULL, rejected)
        assertEquals(AdmissionResult.ACCEPTED, accepted)
    }

    @Test
    fun duplicateIsRejectedUntilWindowExpires() {
        val gate = newGate()

        assertEquals(AdmissionResult.ACCEPTED, gate.admit("same", 10_000L) { true })
        assertEquals(AdmissionResult.DUPLICATE, gate.admit("same", 54_999L) { true })
        assertEquals(AdmissionResult.ACCEPTED, gate.admit("same", 55_000L) { true })
    }

    @Test
    fun oldEntriesAreRemovedAndCapacityRemainsBounded() {
        val gate = newGate(maxEntries = 2)

        assertEquals(AdmissionResult.ACCEPTED, gate.admit("a", 1L) { true })
        assertEquals(AdmissionResult.ACCEPTED, gate.admit("b", 2L) { true })
        assertEquals(AdmissionResult.ACCEPTED, gate.admit("c", 3L) { true })
        assertEquals(AdmissionResult.ACCEPTED, gate.admit("a", 4L) { true })
    }

    @Test
    fun concurrentSameKeyIsEnqueuedExactlyOnce() {
        val gate = newGate()
        val threadCount = 32
        val ready = CountDownLatch(threadCount)
        val start = CountDownLatch(1)
        val enqueueCalls = AtomicInteger(0)
        val accepted = AtomicInteger(0)
        val threads = (0 until threadCount).map {
            Thread {
                ready.countDown()
                start.await()
                val result = gate.admit("shared-key", 100_000L) {
                    enqueueCalls.incrementAndGet()
                    true
                }
                if (result == AdmissionResult.ACCEPTED) accepted.incrementAndGet()
            }.apply { start() }
        }

        assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
        start.countDown()
        threads.forEach { it.join(5_000L) }

        assertTrue(threads.none { it.isAlive })
        assertEquals(1, accepted.get())
        assertEquals(1, enqueueCalls.get())
    }
}
