package com.studio.autoreply

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.UUID
import java.util.concurrent.Executors

/**
 * One-shot AI question panel. It shares AiClient with notification auto-replies,
 * but keeps direct-question consent separate from notification-data consent.
 */
class DirectAiChatPanel(context: Context) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(14.dp(context), 14.dp(context), 14.dp(context), 14.dp(context))
        background = roundedBackground(context, CARD_COLOR, 16f)
    }
    private val questionInput = EditText(context).apply {
        hint = "AI에게 질문 입력"
        setTextColor(TEXT_COLOR)
        setHintTextColor(MUTED_COLOR)
        textSize = 14f
        minLines = 2
        maxLines = 5
        gravity = android.view.Gravity.TOP
        setPadding(12.dp(context), 10.dp(context), 12.dp(context), 10.dp(context))
        background = roundedBackground(context, INPUT_COLOR, 12f)
    }
    private val answerView = TextView(context).apply {
        text = "아직 답변이 없습니다."
        textSize = 13f
        setTextColor(MUTED_COLOR)
        setPadding(0, 12.dp(context), 0, 0)
    }
    private val sendButton = Button(context).apply {
        text = "AI에게 질문"
        isAllCaps = false
        setTextColor(BACKGROUND_COLOR)
        background = roundedBackground(context, ACCENT_COLOR, 12f)
        setOnClickListener { requestAnswer() }
    }

    val view: View
        get() = root

    @Volatile
    private var requestInFlight = false

    init {
        root.addView(questionInput, matchWrap())
        root.addView(sendButton, matchWrap().apply { topMargin = 8.dp(context) })
        root.addView(answerView, matchWrap().apply { topMargin = 4.dp(context) })
    }

    private fun requestAnswer() {
        val prompt = questionInput.text.toString().trim()
        if (prompt.isBlank()) {
            Toast.makeText(root.context, "질문을 입력하세요.", Toast.LENGTH_SHORT).show()
            return
        }
        if (prompt.length > MAX_QUESTION_LENGTH) {
            Toast.makeText(
                root.context,
                "질문은 ${MAX_QUESTION_LENGTH}자 이하로 입력하세요.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (requestInFlight) return

        if (!hasDirectConsent()) {
            AlertDialog.Builder(root.context)
                .setTitle("질문 내용을 AI 공급자에게 전송합니다")
                .setMessage(
                    "직접 입력한 질문 내용이 설정한 HTTPS AI API 주소로 전송됩니다. " +
                        "공급자와 모델에 따라 외부 서비스의 데이터 처리 및 요금 정책이 적용됩니다. " +
                        "이 동의는 직접 질문 기능에만 적용되며, 알림 메시지 자동 답장 동의와 별개입니다."
                )
                .setNegativeButton("취소", null)
                .setPositiveButton("동의하고 질문") { _, _ ->
                    saveDirectConsent()
                    submit(prompt)
                }
                .show()
            return
        }
        submit(prompt)
    }

    private fun submit(prompt: String) {
        if (SecretStore.read(appContext).isBlank()) {
            Toast.makeText(root.context, "설정에서 AI API 키를 먼저 등록하세요.", Toast.LENGTH_LONG).show()
            return
        }

        requestInFlight = true
        sendButton.isEnabled = false
        sendButton.text = "답변 생성 중…"
        answerView.setTextColor(MUTED_COLOR)
        answerView.text = "AI가 답변을 생성하고 있습니다."

        executor.execute {
            val result = try {
                AiClient.generateReply(
                    appContext,
                    prompt,
                    "direct-${UUID.randomUUID()}"
                )
            } catch (error: Exception) {
                "답변 생성 실패: ${error.message ?: error.javaClass.simpleName}"
            }

            root.post {
                requestInFlight = false
                sendButton.isEnabled = true
                sendButton.text = "AI에게 질문"
                answerView.setTextColor(TEXT_COLOR)
                answerView.text = "질문\n$prompt\n\n답변\n$result"
            }
        }
    }

    private fun hasDirectConsent(): Boolean {
        val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return preferences.getBoolean(KEY_DIRECT_AI_CONSENT, false) &&
            preferences.getString(KEY_APPROVED_ENDPOINT, null) == configuredEndpoint()
    }

    private fun saveDirectConsent() {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DIRECT_AI_CONSENT, true)
            .putString(KEY_APPROVED_ENDPOINT, configuredEndpoint())
            .apply()
    }

    private fun configuredEndpoint(): String {
        val provider = StudioPrefs.get(appContext, "provider", "Groq")
        val fallback = if (provider == "NVIDIA") {
            "https://integrate.api.nvidia.com/v1/chat/completions"
        } else {
            "https://api.groq.com/openai/v1/chat/completions"
        }
        return StudioPrefs.get(appContext, "endpoint", fallback).trim()
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    companion object {
        private const val PREFS = "studio_settings"
        private const val KEY_DIRECT_AI_CONSENT = "direct_ai_consent"
        private const val KEY_APPROVED_ENDPOINT = "direct_ai_consent_endpoint"
        private const val MAX_QUESTION_LENGTH = 4_000
        private const val BACKGROUND_COLOR = 0xFF0B1220.toInt()
        private const val CARD_COLOR = 0xFF1A2638.toInt()
        private const val INPUT_COLOR = 0xFF101827.toInt()
        private const val TEXT_COLOR = 0xFFE6EDF7.toInt()
        private const val MUTED_COLOR = 0xFF9AA7B8.toInt()
        private const val ACCENT_COLOR = 0xFFBCCF5F.toInt()
    }
}

private fun Int.dp(context: Context): Int =
    (this * context.resources.displayMetrics.density + 0.5f).toInt()

private fun roundedBackground(
    context: Context,
    color: Int,
    radiusDp: Float
): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = (radiusDp * context.resources.displayMetrics.density)
}
