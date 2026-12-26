package com.studio.autoreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastCommandRouterTest {
    @Test
    fun pingAliasesAreCaseInsensitiveAndIgnoreOuterWhitespace() {
        assertEquals("pong", FastCommandRouter.replyFor("*_ping"))
        assertEquals("pong", FastCommandRouter.replyFor("  *_PING  "))
        assertEquals("pong", FastCommandRouter.replyFor("*_핑"))
    }

    @Test
    fun helpAliasesReturnLocalHelpText() {
        val help = FastCommandRouter.replyFor("*_help")
        assertEquals(help, FastCommandRouter.replyFor(" *_도움말 "))
        org.junit.Assert.assertTrue(help?.contains("*_ping") == true)
    }

    @Test
    fun ordinaryOrExtendedMessagesDoNotTriggerFastReplies() {
        assertNull(FastCommandRouter.replyFor("hello *_ping"))
        assertNull(FastCommandRouter.replyFor("*_ping now"))
        assertNull(FastCommandRouter.replyFor("안녕"))
        assertNull(FastCommandRouter.replyFor(""))
    }
}
