package com.studio.autoreply

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

object AiClient {
    fun generateReply(context: Context, incoming: String, eventId: String): String {
        val provider = StudioPrefs.get(context, "provider", "Groq")
        val endpointDefault = if (provider == "NVIDIA") {
            "https://integrate.api.nvidia.com/v1/chat/completions"
        } else {
            "https://api.groq.com/openai/v1/chat/completions"
        }
        val modelDefault = if (provider == "NVIDIA") {
            "nvidia/nemotron-3-ultra-550b-a55b"
        } else {
            "openai/gpt-oss-120b"
        }

        val endpoint = StudioPrefs.get(context, "endpoint", endpointDefault).trim()
        val model = StudioPrefs.get(context, "model", modelDefault).trim()
        val apiKey = SecretStore.read(context)

        require(apiKey.isNotBlank()) { "API 키가 설정되지 않았습니다." }
        require(endpoint.startsWith("https://", ignoreCase = true)) {
            "HTTPS API 주소만 허용됩니다."
        }
        require(model.isNotBlank()) { "모델 ID를 입력하세요." }

        val messages = JSONArray()
            .put(
                JSONObject()
                    .put("role", "system")
                    .put(
                        "content",
                        "너는 메신저 자동 답장 도우미다. 상대방의 메시지에 자연스럽고 간결한 한국어 반말로 답한다. " +
                            "상대가 존댓말을 쓰거나 업무 대화라면 정중하게 맞춘다. 모르는 사실을 지어내지 말고, " +
                            "민감하거나 중요한 결정은 자동으로 확답하지 말고 짧게 확인을 요청한다. " +
                            "답장 본문만 출력하고 설명이나 인용 부호를 덧붙이지 않는다."
                    )
            )
            .put(JSONObject().put("role", "user").put("content", incoming))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.7)
            .put("max_tokens", 400)

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            doInput = true
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }

        val requestStartedAt = SystemClock.elapsedRealtime()
        connection.outputStream.use {
            it.write(body.toString().toByteArray(Charsets.UTF_8))
        }
        val uploadFinishedAt = SystemClock.elapsedRealtime()

        val status = connection.responseCode
        val responseHeadersAt = SystemClock.elapsedRealtime()
        if (status !in 200..299) {
            // 오류 응답도 가능한 범위에서 끝까지 읽어 연결 풀 재사용을 돕습니다.
            connection.errorStream?.use { readLimited(it, MAX_ERROR_CHARS) }
            throw IllegalStateException("AI API HTTP $status")
        }

        // 응답 스트림을 EOF까지 읽고 닫습니다. disconnect()는 정상 응답 후
        // keep-alive 소켓까지 닫을 수 있어 호출하지 않습니다.
        val response = connection.inputStream.use { readLimited(it, MAX_RESPONSE_CHARS) }
        val bodyFinishedAt = SystemClock.elapsedRealtime()
        val content = JSONObject(response)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .optString("content")
            .trim()
        val parsedAt = SystemClock.elapsedRealtime()

        require(content.isNotBlank()) { "AI 응답이 비어 있습니다." }
        Log.i(
            PERF_TAG,
            "event=$eventId upload_ms=${uploadFinishedAt - requestStartedAt} " +
                "response_wait_ms=${responseHeadersAt - uploadFinishedAt} " +
                "body_read_ms=${bodyFinishedAt - responseHeadersAt} " +
                "parse_ms=${parsedAt - bodyFinishedAt} " +
                "http_total_ms=${parsedAt - requestStartedAt}"
        )
        return content.take(MAX_REPLY_CHARS)
    }

    private fun readLimited(input: InputStream, maxChars: Int): String {
        val reader = input.bufferedReader(Charsets.UTF_8)
        val output = StringBuilder()
        val buffer = CharArray(4096)
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            if (output.length + count > maxChars) {
                throw IllegalStateException("AI API 응답이 허용 크기를 초과했습니다.")
            }
            output.append(buffer, 0, count)
        }
        return output.toString()
    }

    private const val PERF_TAG = "STUDIO_PERF"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000
    private const val MAX_RESPONSE_CHARS = 65_536
    private const val MAX_ERROR_CHARS = 8_192
    private const val MAX_REPLY_CHARS = 1_200
}
