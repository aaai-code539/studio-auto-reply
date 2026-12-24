package com.studio.autoreply

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Compact, list-first developer workspace inspired by classic Android bot utilities. */
class MainActivity : Activity() {
    private lateinit var repository: ScriptRepository
    private lateinit var contentHost: LinearLayout
    private lateinit var tabScripts: TextView
    private lateinit var tabRuntime: TextView
    private lateinit var tabSettings: TextView
    private var selectedTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ScriptRepository(this)
        if (StudioPrefs.autoReply(this)) StudioPrefs.setAutoReply(this, false)
        window.statusBarColor = StudioUi.background
        window.navigationBarColor = StudioUi.background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
        buildShell()
        renderTab()
    }

    override fun onResume() {
        super.onResume()
        if (::contentHost.isInitialized) renderTab()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(StudioUi.background)
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 18), StudioUi.dp(this@MainActivity, 10),
                StudioUi.dp(this@MainActivity, 14), StudioUi.dp(this@MainActivity, 10))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 0)
        }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(StudioUi.label(this, "STUDIO", 20f, StudioUi.text, true))
        titleBlock.addView(StudioUi.label(this, "BOT DEVELOPMENT", 9f, StudioUi.muted, true))
        toolbar.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(StudioUi.chip(this, BuildConfig.CHANNEL_NAME.uppercase(), StudioUi.cyan))
        root.addView(toolbar)
        root.addView(View(this).apply { setBackgroundColor(StudioUi.border) },
            LinearLayout.LayoutParams(-1, StudioUi.dp(this, 1)))

        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 16), StudioUi.dp(this@MainActivity, 14),
                StudioUi.dp(this@MainActivity, 16), StudioUi.dp(this@MainActivity, 8))
        }
        root.addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 7),
                StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 7))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 0)
        }
        tabScripts = navItem("▤", "스크립트") { selectTab(0) }
        tabRuntime = navItem("⌘", "런타임") { selectTab(1) }
        tabSettings = navItem("⚙", "설정") { selectTab(2) }
        nav.addView(tabScripts, LinearLayout.LayoutParams(0, StudioUi.dp(this, 54), 1f))
        nav.addView(tabRuntime, LinearLayout.LayoutParams(0, StudioUi.dp(this, 54), 1f))
        nav.addView(tabSettings, LinearLayout.LayoutParams(0, StudioUi.dp(this, 54), 1f))
        root.addView(nav)
        setContentView(root)
    }

    private fun navItem(symbol: String, label: String, click: () -> Unit): TextView =
        TextView(this).apply {
            text = "$symbol\n$label"
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setLineSpacing(StudioUi.dp(this@MainActivity, 3).toFloat(), 1f)
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun selectTab(index: Int) {
        selectedTab = index
        renderTab()
    }

    private fun renderTab() {
        if (!::contentHost.isInitialized) return
        tabScripts.setTextColor(if (selectedTab == 0) StudioUi.accent else StudioUi.muted)
        tabRuntime.setTextColor(if (selectedTab == 1) StudioUi.accent else StudioUi.muted)
        tabSettings.setTextColor(if (selectedTab == 2) StudioUi.accent else StudioUi.muted)
        contentHost.removeAllViews()
        when (selectedTab) {
            0 -> showScripts()
            1 -> showRuntime()
            else -> showSettings()
        }
    }

    private fun showScripts() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(StudioUi.label(this, "스크립트", 21f, StudioUi.text, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(StudioUi.action(this, "＋ 추가", true) { openEditor(createNew = true) })
        contentHost.addView(header)

        val documents = repository.list()
        StudioUi.addGap(this, contentHost, 8)
        contentHost.addView(StudioUi.label(this, "기기에 저장된 자동화 코드 ${documents.size}개", 12f, StudioUi.muted))

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        if (documents.isEmpty()) {
            val empty = StudioUi.panel(this, 18).apply { gravity = Gravity.CENTER }
            StudioUi.addGap(this, empty, 14)
            empty.addView(StudioUi.label(this, "저장된 스크립트가 없습니다.", 15f, StudioUi.text, true))
            StudioUi.addGap(this, empty, 7)
            empty.addView(StudioUi.label(this, "＋ 추가를 눌러 첫 자동화를 만들어 보세요.", 12f, StudioUi.muted))
            StudioUi.addGap(this, empty, 14)
            list.addView(empty, StudioUi.margin(this, top = 14))
        } else {
            documents.forEachIndexed { index, document ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 13),
                        StudioUi.dp(this@MainActivity, 10), StudioUi.dp(this@MainActivity, 13))
                    background = StudioUi.shape(this@MainActivity, StudioUi.surface, 12)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openEditor(document.id, document.language.name, document.name) }
                }
                val fileIcon = StudioUi.label(this, document.language.fileExtension.uppercase(), 10f, StudioUi.cyan, true).apply {
                    gravity = Gravity.CENTER
                    background = StudioUi.shape(this@MainActivity, StudioUi.surfaceRaised, 8)
                    setPadding(StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 10),
                        StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 10))
                }
                row.addView(fileIcon)
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 12), 0, 0, 0)
                }
                details.addView(StudioUi.label(this, document.name, 14f, StudioUi.text, true))
                StudioUi.addGap(this, details, 4)
                details.addView(StudioUi.label(
                    this, "${document.language.displayName}  ·  .${document.language.fileExtension}",
                    11f, StudioUi.muted
                ))
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(StudioUi.label(this, "›", 23f, StudioUi.muted))
                list.addView(row, StudioUi.margin(this, top = 5, bottom = 5))
                if (index < documents.lastIndex) {
                    list.addView(View(this).apply { setBackgroundColor(StudioUi.border) },
                        LinearLayout.LayoutParams(-1, StudioUi.dp(this, 1)))
                }
            }
        }
        contentHost.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun showRuntime() {
        contentHost.addView(StudioUi.label(this, "런타임", 21f, StudioUi.text, true))
        StudioUi.addGap(this, contentHost, 5)
        contentHost.addView(StudioUi.label(this, "현재 기기에서 실행할 수 있는 스크립트 엔진", 12f, StudioUi.muted))
        StudioUi.addGap(this, contentHost, 14)
        runtimeRow("JavaScript", "Rhino 1.7.15", "실행 가능", StudioUi.green)
        runtimeRow("Python", "CPython 3.13 · Chaquopy", "실행 가능", StudioUi.green)
        StudioUi.addGap(this, contentHost, 18)
        contentHost.addView(StudioUi.label(this, "파일 형식", 15f, StudioUi.text, true))
        StudioUi.addGap(this, contentHost, 7)
        val panel = StudioUi.panel(this, 14)
        panel.addView(StudioUi.label(this,
            "JS · PY · TS · KT · JAVA · LUA · C · C++ · C# · GO · RUST · PHP · RUBY · DART · SQL · HTML · CSS",
            12f, StudioUi.muted))
        StudioUi.addGap(this, panel, 8)
        panel.addView(StudioUi.label(this, "JavaScript와 Python 외 형식은 현재 편집·저장만 지원합니다.", 11f, StudioUi.amber))
        contentHost.addView(panel)
        StudioUi.addGap(this, contentHost, 18)
        val info = StudioUi.panel(this, 14)
        info.addView(StudioUi.label(this, "자동화 우선 구조", 14f, StudioUi.text, true))
        StudioUi.addGap(this, info, 5)
        info.addView(StudioUi.label(this,
            "AI 답장 없이도 로컬 스크립트를 작성하고 실행할 수 있습니다. 이벤트·타이머·메시징 API는 단계적으로 연결합니다.",
            12f, StudioUi.muted))
        contentHost.addView(info)
    }

    private fun runtimeRow(name: String, engine: String, status: String, color: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 13),
                StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 13))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 12, StudioUi.border)
        }
        val textBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textBlock.addView(StudioUi.label(this, name, 14f, StudioUi.text, true))
        StudioUi.addGap(this, textBlock, 4)
        textBlock.addView(StudioUi.label(this, engine, 11f, StudioUi.muted))
        row.addView(textBlock, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(StudioUi.chip(this, status, color))
        contentHost.addView(row, StudioUi.margin(this, bottom = 8))
    }

    private fun showSettings() {
        contentHost.addView(StudioUi.label(this, "설정", 21f, StudioUi.text, true))
        StudioUi.addGap(this, contentHost, 14)
        val permissionPanel = StudioUi.panel(this, 14)
        permissionPanel.addView(StudioUi.label(this, "알림 접근 권한", 14f, StudioUi.text, true))
        StudioUi.addGap(this, permissionPanel, 6)
        val enabled = hasNotificationAccess()
        permissionPanel.addView(StudioUi.label(this,
            if (enabled) "허용됨 · 알림 이벤트 연동에 사용할 수 있습니다."
            else "현재 꺼져 있습니다. 알림 이벤트를 사용할 때만 허용하세요.",
            12f, if (enabled) StudioUi.green else StudioUi.muted))
        StudioUi.addGap(this, permissionPanel, 10)
        permissionPanel.addView(StudioUi.action(this, "알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        contentHost.addView(permissionPanel)

        StudioUi.addGap(this, contentHost, 10)
        val aiPanel = StudioUi.panel(this, 14)
        aiPanel.addView(StudioUi.label(this, "AI 연동", 14f, StudioUi.text, true))
        StudioUi.addGap(this, aiPanel, 6)
        aiPanel.addView(StudioUi.label(this,
            "AI는 선택 기능입니다. 공급자·모델·API 키는 앱 사용자 화면에 노출하지 않으며, 관리형 백엔드 연동은 아직 준비 중입니다.",
            12f, StudioUi.muted))
        StudioUi.addGap(this, aiPanel, 9)
        aiPanel.addView(StudioUi.chip(this, "BACKEND 연동 예정", StudioUi.amber))
        contentHost.addView(aiPanel)

        StudioUi.addGap(this, contentHost, 10)
        val about = StudioUi.panel(this, 14)
        about.addView(StudioUi.label(this, "STUDIO", 14f, StudioUi.text, true))
        StudioUi.addGap(this, about, 4)
        about.addView(StudioUi.label(this, "Developer-first bot automation workspace", 11f, StudioUi.muted))
        contentHost.addView(about)
    }

    private fun openEditor(id: String? = null, language: String? = null, name: String? = null, createNew: Boolean = false) {
        val editorIntent = Intent(this, ScriptStudioActivity::class.java)
        if (id != null) {
            editorIntent.putExtra("script_id", id)
            editorIntent.putExtra("script_language", language)
            editorIntent.putExtra("script_name", name)
        }
        if (createNew) editorIntent.putExtra("create_new", true)
        startActivity(editorIntent)
    }

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val component = ComponentName(this, StudioNotificationListener::class.java)
        return enabled.split(":").any { ComponentName.unflattenFromString(it) == component }
    }
}
