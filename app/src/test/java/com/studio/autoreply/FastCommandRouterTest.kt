package com.studio.autoreply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastCommandRouterTest {
    @Test
    fun pingAliasesAreCaseInsensitiveAndIgnoreOuterWhitespace() {
        assertEquals("pong", FastCommandRouter.replyFor("!ping"))
        assertEquals("pong", FastCommandRouter.replyFor("  !PING  "))
        assertEquals("pong", FastCommandRouter.replyFor("!핑"))
    }

    @Test
    fun helpAliasesReturnLocalHelpText() {
        val help = FastCommandRouter.replyFor("!help")
        assertEquals(help, FastCommandRouter.replyFor(" !도움말 "))
        org.junit.Assert.assertTrue(help?.contains("!ping") == true)
    }

    @Test
    fun ordinaryOrExtendedMessagesDoNotTriggerFastReplies() {
        assertNull(FastCommandRouter.replyFor("hello !ping"))
        assertNull(FastCommandRouter.replyFor("!ping now"))
        assertNull(FastCommandRouter.replyFor("안녕"))
        assertNull(FastCommandRouter.replyFor(""))
    }
}
