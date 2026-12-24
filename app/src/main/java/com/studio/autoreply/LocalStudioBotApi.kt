package com.studio.autoreply

import android.content.Context
import android.util.Log

/** Initial local capability implementation. Messaging and network remain disabled until permission APIs are added. */
class LocalStudioBotApi(context: Context) : StudioBotApi {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("studio_script_storage", Context.MODE_PRIVATE)

    override fun log(message: String) {
        Log.i("STUDIO_SCRIPT", message.take(2_000))
        StudioConsole.info(message)
    }

    override fun reply(conversationId: String, message: String) {
        throw SecurityException("메시지 전송 API는 권한 시스템 구현 후 활성화됩니다.")
    }

    override fun getValue(key: String): String? {
        validateKey(key)
        return prefs.getString(key, null)
    }

    override fun putValue(key: String, value: String) {
        validateKey(key)
        require(value.length <= 16_000) { "저장 값이 너무 큽니다." }
        prefs.edit().putString(key, value).apply()
    }

    override fun httpGet(url: String): String {
        throw SecurityException("네트워크 API는 도메인별 권한 시스템 구현 후 활성화됩니다.")
    }

    override fun httpPost(url: String, jsonBody: String): String {
        throw SecurityException("네트워크 API는 도메인별 권한 시스템 구현 후 활성화됩니다.")
    }

    private fun validateKey(key: String) {
        require(key.isNotBlank() && key.length <= 120 && key.none { it.isISOControl() }) {
            "저장소 키가 올바르지 않습니다."
        }
    }
}
