package com.studio.autoreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioScriptRuntimeEventIsolationTest {
    @Test
    fun staleEventCannotReplyIntoTheNextConversation() {
        val runtime = StudioScriptRuntime { System.nanoTime() }
        val replies = mutableListOf<String>()
        val script = """
            var previousEvent = null;
            Studio.on("message", function(event) {
                if (event.content === "first") {
                    previousEvent = event;
                    event.reply("first-reply");
                    return;
                }
                previousEvent.reply("stale-reply");
                event.reply("second-reply");
            });
        """.trimIndent()

        val first = runtime.dispatch(
            id = "event-isolation",
            scriptSource = script,
            room = "room-a",
            message = "first",
            sender = "sender-a",
            isGroup = true,
            reply = { replies.add("room-a:$it") }
        )
        assertTrue("First dispatch failed: ${first.error}", first.success)

        val second = runtime.dispatch(
            id = "event-isolation",
            scriptSource = script,
            room = "room-b",
            message = "second",
            sender = "sender-b",
            isGroup = true,
            reply = { replies.add("room-b:$it") }
        )

        assertFalse("A stale event must be rejected", second.success)
        assertEquals(listOf("room-a:first-reply"), replies)
    }
}
