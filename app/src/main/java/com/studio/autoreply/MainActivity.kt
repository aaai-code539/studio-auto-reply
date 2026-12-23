package com.studio.autoreply

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var provider: EditText
    private lateinit var endpoint: EditText
    private lateinit var model: EditText
    private lateinit var apiKey: EditText
    private lateinit var autoReplyButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        content.addView(TextView(this).apply {
            text = "\n기본값\nGroq: openai/gpt-oss-120b\nNVIDIA: nvidia/nemotron-3-ultra-550b-a55b\n\n" +
                "카카오톡 알림에 답장 액션이 포함된 경우에만 동작합니다. 자동 답장을 켜기 전에 " +
                "알림 접근 권한을 허용하고, API 공급자·모델·키를 설정하세요. API 키는 기기 내에서 암호화해 보관합니다."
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
        StudioPrefs.set(this, "provider", selected)
        StudioPrefs.set(this, "endpoint", endpoint.text.toString().trim())
        StudioPrefs.set(this, "model", model.text.toString().trim())
        SecretStore.save(this, apiKey.text.toString().trim())
        Toast.makeText(this, "설정을 저장했습니다.", Toast.LENGTH_SHORT).show()
    }

    private fun toggleAutoReply() {
        val enabled = !StudioPrefs.autoReply(this)
        if (enabled && !hasNotificationAccess()) {
            Toast.makeText(this, "먼저 알림 접근 권한을 허용하세요.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }
        if (enabled && SecretStore.read(this).isBlank()) {
            Toast.makeText(this, "먼저 API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        StudioPrefs.setAutoReply(this, enabled)
        refreshStatus()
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
        status.text = "알림 접근: $permission\n자동 답장: $auto"
        autoReplyButton.text = if (StudioPrefs.autoReply(this)) "자동 답장 끄기" else "자동 답장 켜기"
    }
}
