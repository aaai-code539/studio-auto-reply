package com.studio.autoreply

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var provider: EditText
    private lateinit var endpoint: EditText
    private lateinit var model: EditText
    private lateinit var apiKey: EditText
    private lateinit var autoReplyButton: Button
    private lateinit var benchmarkButton: Button
    private lateinit var benchmarkStatus: TextView
    private val benchmarkExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (StudioPrefs.autoReply(this) && !StudioPrefs.dataTransferConsent(this)) {
            StudioPrefs.setAutoReply(this, false)
        }
        buildScreen()
        loadSettings()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)

        content.addView(TextView(this).apply {
            text = "STUDIO 자동 응답"
            textSize = 25f
        })
        content.addView(TextView(this).apply {
            text = "채널: " + BuildConfig.CHANNEL_NAME + " · " + BuildConfig.VERSION_NAME
            textSize = 13f
        })
        status = TextView(this).apply {
            textSize = 15f
            setPadding(0, 20, 0, 16)
        }
        content.addView(status)
        content.addView(button("스크립트 IDE 열기") {
            startActivity(Intent(this, ScriptStudioActivity::class.java))
        })
        content.addView(button("스크립트 IDE 열기") {
            startActivity(Intent(this, ScriptStudioActivity::class.java))
        })

        content.addView(button("알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        autoReplyButton = button("자동 답장 상태 변경") { toggleAutoReply() }
        content.addView(autoReplyButton)

        content.addView(section("AI 공급자"))
        provider = field("Groq 또는 NVIDIA")
        content.addView(provider)
        endpoint = field("API Endpoint")
        content.addView(endpoint)
        model = field("모델 ID")
        content.addView(model)
        apiKey = field("API Key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        content.addView(apiKey)

        content.addView(button("설정 저장") { saveSettings() })

        content.addView(section("AI 속도 진단"))
        content.addView(TextView(this).apply {
            text = "저장된 공급자와 모델로 테스트 요청 3회를 순차 실행합니다. 실제 카카오톡 답장은 보내지 않습니다. API 사용량이 발생할 수 있습니다."
            textSize = 13f
        })
        benchmarkButton = button("저장된 설정으로 3회 속도 측정") { runBenchmark() }
        content.addView(benchmarkButton)
        benchmarkStatus = TextView(this).apply {
            textSize = 14f
            setPadding(0, 8, 0, 12)
            text = "측정 기록 없음"
        }
        content.addView(benchmarkStatus)

        content.addView(section("개인정보 및 데이터 전송"))
        content.addView(TextView(this).apply {
            text = "STUDIO는 별도 회원 계정이나 중앙 대화 저장 서버를 사용하지 않습니다. API 설정과 암호화된 API 키는 이 앱이 설치된 기기의 앱 전용 저장공간에 보관됩니다. 자동 답장을 사용하면 알림에서 확인한 상대 표시 이름과 메시지 내용이 설정한 API 주소로 전송됩니다. 기본 주소는 Groq 또는 NVIDIA이며, API 주소를 직접 변경했다면 해당 주소 운영자가 데이터를 처리합니다. API 사용 요금이 발생할 수 있습니다."
            textSize = 13f
        })
        content.addView(button("AI 데이터 전송 동의 철회") {
            StudioPrefs.setAutoReply(this, false)
            StudioPrefs.setDataTransferConsent(this, false)
            refreshStatus()
            Toast.makeText(this, "자동 답장을 끄고 AI 데이터 전송 동의를 철회했습니다.", Toast.LENGTH_LONG).show()
        })

        content.addView(TextView(this).apply {
            text = "\n기본값\nGroq: openai/gpt-oss-120b\nNVIDIA: nvidia/nemotron-3-ultra-550b-a55b\n\n" +
                "카카오톡 알림에 답장 액션이 포함된 경우에만 동작합니다. 자동 답장을 켜기 전에 " +
                "알림 접근 권한을 허용하고, AI 공급자·모델·키를 설정하세요. API 키는 기기 내에서 암호화해 보관합니다."
            textSize = 13f
        })

        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
    }

    private fun section(value: String) = TextView(this).apply {
        text = value
        textSize = 18f
        setPadding(0, 22, 0, 8)
    }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setSingleLine(true)
        textSize = 15f
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        minHeight = 48
        setOnClickListener { action() }
    }

    private fun loadSettings() {
        provider.setText(StudioPrefs.get(this, "provider", "Groq"))
        val p = provider.text.toString()
        endpoint.setText(StudioPrefs.get(
            this, "endpoint",
            if (p == "NVIDIA") "https://integrate.api.nvidia.com/v1/chat/completions"
            else "https://api.groq.com/openai/v1/chat/completions"
        ))
        model.setText(StudioPrefs.get(
            this, "model",
            if (p == "NVIDIA") "nvidia/nemotron-3-ultra-550b-a55b" else "openai/gpt-oss-120b"
        ))
        apiKey.setText(SecretStore.read(this))
    }

    private fun saveSettings() {
        val selected = provider.text.toString().trim()
        if (selected != "Groq" && selected != "NVIDIA") {
            Toast.makeText(this, "공급자는 Groq 또는 NVIDIA로 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!endpoint.text.toString().trim().startsWith("https://")) {
            Toast.makeText(this, "HTTPS API 주소를 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (model.text.toString().trim().isBlank()) {
            Toast.makeText(this, "모델 ID를 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }
        StudioPrefs.set(this, "provider", selected)
        StudioPrefs.set(this, "endpoint", endpoint.text.toString().trim())
        StudioPrefs.set(this, "model", model.text.toString().trim())
        SecretStore.save(this, apiKey.text.toString().trim())
        Toast.makeText(this, "설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun runBenchmark() {
        if (benchmarkButton.isEnabled.not()) return
        val selected = provider.text.toString().trim()
        val selectedEndpoint = endpoint.text.toString().trim()
        val selectedModel = model.text.toString().trim()
        val key = apiKey.text.toString().trim()
        if (selected != "Groq" && selected != "NVIDIA") {
            Toast.makeText(this, "공급자는 Groq 또는 NVIDIA로 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!selectedEndpoint.startsWith("https://") || selectedModel.isBlank() || key.isBlank()) {
            Toast.makeText(this, "HTTPS 주소, 모델 ID, API 키를 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }

        saveSettings()
        benchmarkButton.isEnabled = false
        benchmarkButton.text = "측정 중…"
        benchmarkStatus.text = "3회 요청을 순차 실행하고 있습니다. 잠시 기다려 주세요."
        benchmarkExecutor.execute {
            val durations = ArrayList<Long>()
            var failure: String? = null
            for (index in 1..3) {
                try {
                    val started = SystemClock.elapsedRealtime()
                    val answer = AiClient.generateReply(
                        this,
                        "속도 측정 테스트입니다. '확인'이라고만 답하세요.",
                        "benchmark$index"
                    )
                    val elapsed = SystemClock.elapsedRealtime() - started
                    if (answer.isBlank()) throw IllegalStateException("빈 응답")
                    durations.add(elapsed)
                } catch (error: Exception) {
                    failure = error.message ?: error.javaClass.simpleName
                    break
                }
            }

            runOnUiThread {
                benchmarkButton.isEnabled = true
                benchmarkButton.text = "저장된 설정으로 3회 속도 측정"
                if (failure != null) {
                    benchmarkStatus.text = "측정 실패: $failure\nAPI 설정과 공급자별 모델 접근 권한을 확인하세요."
                } else {
                    val sorted = durations.sorted()
                    val average = durations.sum() / durations.size
                    val median = sorted[sorted.size / 2]
                    val p95 = sorted[((sorted.size * 95 + 99) / 100 - 1).coerceIn(0, sorted.lastIndex)]
                    benchmarkStatus.text =
                        "공급자: $selected · 모델: $selectedModel\n" +
                            "측정: 3회 성공\n평균: ${average}ms\n중앙값: ${median}ms\nP95(3회 표본): ${p95}ms"
                }
            }
        }
    }

    private fun toggleAutoReply() {
        val enabled = !StudioPrefs.autoReply(this)
        if (!enabled) {
            StudioPrefs.setAutoReply(this, false)
            refreshStatus()
            return
        }
        if (!hasNotificationAccess()) {
            Toast.makeText(this, "먼저 알림 접근 권한을 허용하세요.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }
        if (SecretStore.read(this).isBlank()) {
            Toast.makeText(this, "먼저 API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!StudioPrefs.dataTransferConsent(this)) {
            showDataTransferConsent()
            return
        }
        StudioPrefs.setAutoReply(this, true)
        refreshStatus()
    }

    private fun showDataTransferConsent() {
        AlertDialog.Builder(this)
            .setTitle("AI 공급자에게 메시지를 전송합니다")
            .setMessage(
                "자동 답장을 생성하기 위해 카카오톡 알림에서 확인한 상대 표시 이름과 메시지 내용이 " +
                    "현재 설정한 API 주소로 전송됩니다. 기본 주소는 Groq 또는 NVIDIA이며, API 주소를 직접 변경했다면 해당 주소 운영자가 데이터를 처리합니다. " +
                    "STUDIO는 이 대화 내용을 자체 서버에 저장하지 않습니다. API 사용 요금은 해당 API 계정에 청구될 수 있습니다. " +
                    "동의하지 않으면 자동 답장을 켜지 마세요. 설정 화면의 'AI 데이터 전송 동의 철회'로 언제든 동의를 철회할 수 있습니다."
            )
            .setNegativeButton("취소", null)
            .setPositiveButton("동의하고 자동 답장 켜기") { _, _ ->
                StudioPrefs.setDataTransferConsent(this, true)
                StudioPrefs.setAutoReply(this, true)
                refreshStatus()
            }
            .show()
    }

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        val component = ComponentName(this, StudioNotificationListener::class.java)
        return enabled.split(":").any { ComponentName.unflattenFromString(it) == component }
    }

    private fun refreshStatus() {
        val permission = if (hasNotificationAccess()) "허용됨" else "허용되지 않음"
        val auto = if (StudioPrefs.autoReply(this)) "켜짐" else "꺼짐"
        val consent = if (StudioPrefs.dataTransferConsent(this)) "동의함" else "미동의"
        status.text = "알림 접근: $permission\n자동 답장: $auto\nAI 데이터 전송: $consent"
        autoReplyButton.text = if (StudioPrefs.autoReply(this)) "자동 답장 끄기" else "자동 답장 켜기"
    }

    override fun onDestroy() {
        benchmarkExecutor.shutdownNow()
        super.onDestroy()
    }
}
