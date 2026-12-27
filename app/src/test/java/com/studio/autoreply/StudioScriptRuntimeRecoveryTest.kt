package com.studio.autoreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioScriptRuntimeRecoveryTest {
    @Test
    fun invalidScriptDoesNotPoisonRuntimeCache() {
        val runtime = StudioScriptRuntime { System.nanoTime() }
        val replies = mutableListOf<String>()

        val invalid = runtime.dispatch(
            id = "same-script",
            scriptSource = "Studio.on(\"message\", function(event) {",
            room = "room",
            message = "first",
            sender = "sender",
            isGroup = false,
            reply = { replies.add(it) }
        )
        assertFalse(invalid.success)

        val validSource = """
            Studio.on("message", function(event) {
                event.reply("ok:" + event.content);
            });
        """.trimIndent()

        val recovered = runtime.dispatch(
            id = "same-script",
            scriptSource = validSource,
            room = "room",
            message = "second",
            sender = "sender",
            isGroup = false,
            reply = { replies.add(it) }
        )

        assertTrue("Recovery failed: ${recovered.error}", recovered.success)
        assertEquals(listOf("ok:second"), replies)
    }

    @Test
    fun topLevelFailureDoesNotCommitPartialListenerRegistration() {
        val runtime = StudioScriptRuntime { System.nanoTime() }
        val replies = mutableListOf<String>()

        val failingSource = """
            Studio.on("message", function(event) {
                event.reply("partial");
            });
            throw new Error("initialization failed");
        """.trimIndent()

        val failed = runtime.dispatch(
            id = "init-script",
            scriptSource = failingSource,
            room = "room",
            message = "first",
            sender = "sender",
            isGroup = false,
            reply = { replies.add(it) }
        )
        assertFalse(failed.success)
        assertTrue(replies.isEmpty())

        val validSource = """
            Studio.on("message", function(event) {
                event.reply("ready");
            });
        """.trimIndent()
        val recovered = runtime.dispatch(
            id = "init-script",
            scriptSource = validSource,
            room = "room",
            message = "second",
            sender = "sender",
            isGroup = false,
            reply = { replies.add(it) }
        )

        assertTrue("Recovery failed: ${recovered.error}", recovered.success)
        assertEquals(listOf("ready"), replies)
    }
}
