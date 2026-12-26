package com.studio.autoreply

import java.util.Locale

/** Small, deterministic reply path that avoids AI/network work. */
internal object FastCommandRouter {
    private const val HELP_REPLY =
        "STUDIO 빠른 명령\n*_ping 또는 *_핑 · 응답 확인\n*_help 또는 *_도움말 · 명령 안내"

    fun replyFor(message: String): String? =
        when (message.trim().lowercase(Locale.ROOT)) {
            "*_ping", "*_핑" -> "pong"
            "*_help", "*_도움말" -> HELP_REPLY
            else -> null
        }
}
