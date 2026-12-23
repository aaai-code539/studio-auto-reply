package com.studio.autoreply

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AiClient {
    fun generateReply(context: android.content.Context, incoming: String): String {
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
        require(endpoint.startsWith("https://")) { "HTTPS API 주소만 허용됩니다." }
        require(model.isNotBlank()) { "모델 ID를 입력하세요." }

        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put(
                "content",
                "너는 메신저 자동 답장 도우미다. 상대방의 메시지에 자연스럽고 간결한 한국어 반말로 답한다. " +
                    "상대가 존댓말을 쓰거나 업무 대화라면 정중하게 맞춘다. 모르는 사실을 지어내지 말고, " +
                    "민감하거나 중요한 결정은 자동으로 확답하지 말고 짧게 확인을 요청한다. 답장 본문만 출력한다."
            ))
            .put(JSONObject().put("role", "user").put("content", incoming))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.7)
            .put("max_tokens", 400)

        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 25000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }

        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IllegalStateException("AI API HTTP $status: " + response.take(500))
            }
            val content = JSONObject(response)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content")
                .trim()
            require(content.isNotBlank()) { "AI 응답이 비어 있습니다." }
            return content.take(1500)
        } finally {
            connection.disconnect()
        }
    }
}
