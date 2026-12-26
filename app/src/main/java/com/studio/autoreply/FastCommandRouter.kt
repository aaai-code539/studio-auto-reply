package com.studio.autoreply

import java.util.Locale

/** Small, deterministic reply path that avoids AI/network work. */
internal object FastCommandRouter {
    private const val HELP_REPLY =
        "STUDIO 빠른 명령\\n!ping 또는 !핑 · 응답 확인\\n!help 또는 !도움말 · 명령 안내"

    fun replyFor(message: String): String? =
        when (message.trim().lowercase(Locale.ROOT)) {
            "!ping", "!핑" -> "pong"
            "!help", "!도움말" -> HELP_REPLY
            else -> null
        }
}
