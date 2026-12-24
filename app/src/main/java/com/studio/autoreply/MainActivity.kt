package com.studio.autoreply

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var permissionStatus: android.widget.TextView
    private lateinit var scriptsSummary: android.widget.TextView
    private lateinit var repository: ScriptRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ScriptRepository(this)

        // Retire the legacy direct-provider auto-reply path during the developer-workspace migration.
        // This prevents a previously enabled listener from continuing to transmit message data silently.
        if (StudioPrefs.autoReply(this)) StudioPrefs.setAutoReply(this, false)

        window.statusBarColor = StudioUi.background
        window.navigationBarColor = StudioUi.background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::permissionStatus.isInitialized) refreshPermissionStatus()
        if (::scriptsSummary.isInitialized) refreshScripts()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(StudioUi.background)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 20), StudioUi.dp(this@MainActivity, 18),
                StudioUi.dp(this@MainActivity, 20), StudioUi.dp(this@MainActivity, 28))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(StudioUi.label(this, "STUDIO", 22f, StudioUi.text, true))
        brand.addView(StudioUi.label(this, "DEVELOPER WORKSPACE", 10f, StudioUi.muted, true))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(StudioUi.chip(this, BuildConfig.CHANNEL_NAME.uppercase(), StudioUi.cyan))
        content.addView(header)
        StudioUi.addGap(this, content, 22)

        val hero = StudioUi.panel(this, 20)
        hero.background = StudioUi.shape(this, 0xFF171E32.toInt(), 22, 0xFF34365E.toInt())
        hero.addView(StudioUi.chip(this, "LOCAL AUTOMATION ENGINE", StudioUi.cyan))
        StudioUi.addGap(this, hero, 14)
        hero.addView(StudioUi.label(this, "자동화를 직접 설계하고\n코드로 실행하세요.", 25f, StudioUi.text, true))
        StudioUi.addGap(this, hero, 9)
        hero.addView(StudioUi.label(
            this,
            "AI 답장에 종속되지 않는 개발 환경. 스크립트와 이벤트를 중심으로 기기 안에서 자동화를 구성합니다.",
            13f, StudioUi.muted
        ))
        StudioUi.addGap(this, hero, 18)
        val heroActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        heroActions.addView(StudioUi.action(this, "＋ 새 스크립트", true) {
            startActivity(Intent(this@MainActivity, ScriptStudioActivity::class.java).putExtra("create_new", true))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        StudioUi.addRowGap(this, heroActions, 9)
        heroActions.addView(StudioUi.action(this, "파일 열기") {
            startActivity(Intent(this@MainActivity, ScriptStudioActivity::class.java).putExtra("show_files", true))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(heroActions)
        content.addView(hero)

        StudioUi.addGap(this, content, 22)
        content.addView(StudioUi.section(this, "실행 환경"))
        val runtimeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        runtimeRow.addView(runtimeCard("JavaScript", "RHINO", "실행 가능", StudioUi.green),
            LinearLayout.LayoutParams(0, -2, 1f))
        StudioUi.addRowGap(this, runtimeRow, 10)
        runtimeRow.addView(runtimeCard("Python", "CPYTHON 3.13", "실행 가능", StudioUi.green),
            LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(runtimeRow)

        StudioUi.addGap(this, content, 20)
        val scriptHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scriptHeader.addView(StudioUi.section(this, "최근 스크립트"),
            LinearLayout.LayoutParams(0, -2, 1f))
        scriptHeader.addView(StudioUi.action(this, "전체 보기") {
            startActivity(Intent(this@MainActivity, ScriptStudioActivity::class.java).putExtra("show_files", true))
        })
        content.addView(scriptHeader)
        val recentPanel = StudioUi.panel(this, 14)
        scriptsSummary = StudioUi.label(this, "", 13f, StudioUi.muted)
        recentPanel.addView(scriptsSummary)
        content.addView(recentPanel)

        StudioUi.addGap(this, content, 20)
        content.addView(StudioUi.section(this, "자동화 권한"))
        val permissionPanel = StudioUi.panel(this, 16)
        permissionPanel.addView(StudioUi.label(this, "알림 접근", 15f, StudioUi.text, true))
        StudioUi.addGap(this, permissionPanel, 5)
        permissionStatus = StudioUi.label(this, "", 12f, StudioUi.muted)
        permissionPanel.addView(permissionStatus)
        StudioUi.addGap(this, permissionPanel, 12)
        permissionPanel.addView(StudioUi.action(this, "알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        content.addView(permissionPanel)

        StudioUi.addGap(this, content, 20)
        val aiPanel = StudioUi.panel(this, 16)
        aiPanel.addView(StudioUi.label(this, "AI는 선택 기능입니다", 15f, StudioUi.text, true))
        StudioUi.addGap(this, aiPanel, 6)
        aiPanel.addView(StudioUi.label(
            this,
            "스크립트 자동화가 기본입니다. AI 연동은 필요할 때 스크립트에서 호출하는 구조로 제공할 예정이며, 공급자·모델·API 키 설정은 사용자 화면에 노출하지 않습니다.",
            12f, StudioUi.muted
        ))
        StudioUi.addGap(this, aiPanel, 10)
        aiPanel.addView(StudioUi.chip(this, "AI BACKEND 연동 예정", StudioUi.amber))
        content.addView(aiPanel)

        StudioUi.addGap(this, content, 18)
        content.addView(StudioUi.label(
            this,
            "지원 파일 형식  ·  JS  PY  TS  KT  JAVA  LUA  C/C++  C#  GO  RUST  PHP  RUBY  DART  SQL  HTML  CSS",
            10f, StudioUi.muted
        ))
        setContentView(root)
        refreshPermissionStatus()
        refreshScripts()
    }

    private fun runtimeCard(name: String, engine: String, status: String, statusColor: Int): LinearLayout {
        val card = StudioUi.panel(this, 13)
        card.addView(StudioUi.label(this, name, 15f, StudioUi.text, true))
        StudioUi.addGap(this, card, 5)
        card.addView(StudioUi.label(this, engine, 9f, StudioUi.muted, true))
        StudioUi.addGap(this, card, 9)
        card.addView(StudioUi.chip(this, status, statusColor))
        return card
    }

    private fun refreshScripts() {
        val scripts = repository.list().take(4)
        if (scripts.isEmpty()) {
            scriptsSummary.text = "아직 스크립트가 없습니다. 새 스크립트를 만들어 첫 자동화를 시작하세요."
            return
        }
        scriptsSummary.text = scripts.joinToString("\n\n") {
            "▸  ${it.name}   ·   ${it.language.displayName}"
        }
        scriptsSummary.setTextColor(StudioUi.text)
    }

    private fun refreshPermissionStatus() {
        val enabled = hasNotificationAccess()
        permissionStatus.text = if (enabled) {
            "권한 허용됨 · 알림 이벤트 연동에 사용할 수 있습니다."
        } else {
            "권한이 필요할 때만 허용하세요. 스크립트 편집과 로컬 실행에는 필요하지 않습니다."
        }
        permissionStatus.setTextColor(if (enabled) StudioUi.green else StudioUi.muted)
    }

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?: return false
        val component = ComponentName(this, StudioNotificationListener::class.java)
        return enabled.split(":").any { ComponentName.unflattenFromString(it) == component }
    }
}
