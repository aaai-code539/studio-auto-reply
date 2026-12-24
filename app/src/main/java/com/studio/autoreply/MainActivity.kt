package com.studio.autoreply

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.PrintWriter
import java.io.StringWriter

/** Mobile-first developer workspace. */
class MainActivity : Activity() {
    private lateinit var repository: ScriptRepository
    private lateinit var contentHost: LinearLayout
    private lateinit var tabs: List<TextView>
    private var selectedTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            repository = ScriptRepository(this)
            if (StudioPrefs.autoReply(this)) StudioPrefs.setAutoReply(this, false)
            window.statusBarColor = StudioUi.background
            window.navigationBarColor = StudioUi.background
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                window.isNavigationBarContrastEnforced = false
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(lightBars, lightBars)
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            buildShell()
            renderTab()
            StudioConsole.info("STUDIO workspace opened")
        } catch (error: Throwable) {
            showStartupError(error)
        }
    }

    private fun showStartupError(error: Throwable) {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        val details = writer.toString()
        try {
            openFileOutput("startup-crash.txt", MODE_PRIVATE).use {
                it.write(details.toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
        }
        val message = TextView(this).apply {
            text = "STUDIO 시작 중 오류가 발생했어.\n\n" + error.javaClass.simpleName + ": " +
                (error.message ?: "메시지 없음") + "\n\n아래 오류 내용을 개발자에게 전달해 줘.\n\n" + details
            textSize = 12f
            setTextColor(0xFF111827.toInt())
            setPadding(32, 32, 32, 32)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFFFFFFFF.toInt())
            addView(message)
        }
        setContentView(scroll)
    }
    override fun onResume() {
        super.onResume()
        if (::contentHost.isInitialized) renderTab()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(StudioUi.background)
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    view.setPadding(0, bars.top, 0, bars.bottom)
                    insets
                }
            }
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 20), StudioUi.dp(this@MainActivity, 17),
                StudioUi.dp(this@MainActivity, 20), StudioUi.dp(this@MainActivity, 15))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(StudioUi.label(this, "STUDIO", 21f, StudioUi.text, true))
        brand.addView(StudioUi.label(this, "DEVELOPER WORKSPACE", 10f, StudioUi.muted, true))
        toolbar.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(StudioUi.chip(this, BuildConfig.CHANNEL_NAME.uppercase(), StudioUi.accent))
        root.addView(toolbar)
        root.addView(StudioUi.rule(this))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 18), StudioUi.dp(this@MainActivity, 20),
                StudioUi.dp(this@MainActivity, 18), StudioUi.dp(this@MainActivity, 22))
        }
        scroll.addView(contentHost)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 7),
                StudioUi.dp(this@MainActivity, 8), StudioUi.dp(this@MainActivity, 7))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 0)
        }
        tabs = listOf(
            navItem("▦", "작업공간", 0),
            navItem("</>", "편집기", 1),
            navItem("⌁", "콘솔", 2),
            navItem("⚙", "설정", 3)
        )
        tabs.forEach { nav.addView(it, LinearLayout.LayoutParams(0, StudioUi.dp(this, 58), 1f)) }
        root.addView(nav)
        setContentView(root)
    }

    private fun navItem(symbol: String, label: String, index: Int): TextView =
        TextView(this).apply {
            text = "$symbol\n$label"
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = StudioUi.uiMedium()
            setLineSpacing(StudioUi.dp(this@MainActivity, 4).toFloat(), 1f)
            minHeight = StudioUi.dp(this@MainActivity, 50)
            isClickable = true
            isFocusable = true
            setOnClickListener { selectedTab = index; renderTab() }
        }

    private fun renderTab() {
        if (!::contentHost.isInitialized) return
        tabs.forEachIndexed { index, tab ->
            tab.setTextColor(if (selectedTab == index) StudioUi.accent else StudioUi.muted)
            tab.background = if (selectedTab == index)
                StudioUi.shape(this, StudioUi.selectedSurface, 12) else null
        }
        contentHost.removeAllViews()
        when (selectedTab) {
            0 -> showWorkspace()
            1 -> showEditorHome()
            2 -> showConsole()
            else -> showSettings()
        }
    }

    private fun heading(title: String, subtitle: String? = null) {
        contentHost.addView(StudioUi.label(this, title, 23f, StudioUi.text, true))
        if (subtitle != null) {
            StudioUi.addGap(this, contentHost, 5)
            contentHost.addView(StudioUi.label(this, subtitle, 12f, StudioUi.muted))
        }
        StudioUi.addGap(this, contentHost, 20)
    }

    private fun showWorkspace() {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(StudioUi.label(this, "Workspace", 23f, StudioUi.text, true))
        titleBlock.addView(StudioUi.label(this, "기기에 저장된 스크립트", 12f, StudioUi.muted))
        top.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(StudioUi.action(this, "+ 새 스크립트", true) { openEditor(createNew = true) },
            LinearLayout.LayoutParams(StudioUi.dp(this, 116), StudioUi.dp(this, 46)))
        contentHost.addView(top)
        StudioUi.addGap(this, contentHost, 16)

        val documents = repository.list()
        val search = EditText(this).apply {
            hint = "프로젝트, 스크립트, 언어 검색"
            textSize = 13f
            setSingleLine(true)
            setTextColor(StudioUi.text)
            setHintTextColor(StudioUi.muted)
            setPadding(StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 11),
                StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 11))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 8, StudioUi.border)
        }
        contentHost.addView(search, StudioUi.margin(this, bottom = 10))

        var query = ""
        var activeFilter = "all"
        val scriptRows = mutableListOf<Pair<View, ScriptDocument>>()
        fun applyWorkspaceFilter() {
            scriptRows.forEach { (view, document) ->
                val matchesQuery = query.isBlank() ||
                    document.name.contains(query, ignoreCase = true) ||
                    document.language.displayName.contains(query, ignoreCase = true) ||
                    document.language.fileExtension.contains(query, ignoreCase = true)
                val executable = document.language == ScriptLanguage.JAVASCRIPT ||
                    document.language == ScriptLanguage.PYTHON
                val matchesFilter = when (activeFilter) {
                    "runnable" -> executable
                    "editor" -> !executable
                    else -> true
                }
                view.visibility = if (matchesQuery && matchesFilter) View.VISIBLE else View.GONE
            }
        }

        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("all" to "전체", "runnable" to "실행 가능", "editor" to "편집 전용").forEach { (key, label) ->
            val chip = StudioUi.action(this, label, key == activeFilter) {
                activeFilter = key
                for (i in 0 until filters.childCount) {
                    val child = filters.getChildAt(i)
                    if (child is TextView) {
                        child.background = StudioUi.shape(this, StudioUi.surfaceRaised, 7, StudioUi.border)
                        child.setTextColor(StudioUi.text)
                    }
                    if (child.tag == key && child is TextView) {
                        child.background = StudioUi.shape(this, StudioUi.selectedSurface, 7, StudioUi.accent)
                        child.setTextColor(StudioUi.accent)
                    }
                }
                applyWorkspaceFilter()
            }
            chip.tag = key
            chip.textSize = 12f
            chip.minHeight = StudioUi.dp(this, 36)
            if (key == activeFilter) {
                chip.background = StudioUi.shape(this, StudioUi.selectedSurface, 7, StudioUi.accent)
                chip.setTextColor(StudioUi.accent)
            }
            filters.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
            if (key != "editor") StudioUi.addRowGap(this, filters, 6)
        }
        contentHost.addView(filters)
        StudioUi.addGap(this, contentHost, 16)

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString()?.trim().orEmpty()
                applyWorkspaceFilter()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        section.addView(StudioUi.label(this, "최근 스크립트", 16f, StudioUi.text, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        section.addView(StudioUi.label(this, "${documents.size}개", 11f, StudioUi.muted))
        contentHost.addView(section)
        StudioUi.addGap(this, contentHost, 10)

        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentHost.addView(listHost)
        if (documents.isEmpty()) {
            val empty = StudioUi.panel(this, 18)
            empty.addView(StudioUi.label(this, "아직 스크립트가 없어.", 15f, StudioUi.text, true))
            StudioUi.addGap(this, empty, 7)
            empty.addView(StudioUi.label(this, "새 스크립트를 만들고 바로 실행해 봐.", 12f, StudioUi.muted))
            StudioUi.addGap(this, empty, 15)
            empty.addView(StudioUi.action(this, "첫 스크립트 만들기", true) { openEditor(createNew = true) },
                LinearLayout.LayoutParams(-1, StudioUi.dp(this, 46)))
            listHost.addView(empty)
        } else {
            documents.forEach { document ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 14),
                        StudioUi.dp(this@MainActivity, 13), StudioUi.dp(this@MainActivity, 14))
                    background = StudioUi.shape(this@MainActivity, StudioUi.surface, 8, StudioUi.border)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openEditor(document.id, document.language.name, document.name) }
                }
                row.addView(StudioUi.fileGlyph(this, document.language.fileExtension))
                val detail = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 12), 0, 0, 0)
                }
                detail.addView(StudioUi.label(this, document.name, 14f, StudioUi.text, true))
                StudioUi.addGap(this, detail, 5)
                val runnable = document.language == ScriptLanguage.JAVASCRIPT ||
                    document.language == ScriptLanguage.PYTHON
                detail.addView(StudioUi.label(this,
                    "${document.language.displayName}  ·  ${if (runnable) "실행 가능" else "편집 전용"}  ·  ${StudioUi.relativeTime(document.updatedAt)}",
                    11f, StudioUi.muted))
                row.addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(StudioUi.label(this, "›", 24f, StudioUi.muted))
                listHost.addView(row, StudioUi.margin(this, bottom = 8))
                scriptRows.add(row to document)
            }
        }
        applyWorkspaceFilter()
    }

    private fun runtimeItem(code: String, name: String, engine: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 12),
                StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 12))
            background = StudioUi.shape(this@MainActivity, StudioUi.surfaceRaised, 10)
            addView(StudioUi.label(this@MainActivity, code, 11f, StudioUi.accent, true))
            StudioUi.addGap(this@MainActivity, this, 5)
            addView(StudioUi.label(this@MainActivity, name, 13f, StudioUi.text, true))
            StudioUi.addGap(this@MainActivity, this, 3)
            addView(StudioUi.label(this@MainActivity, engine, 10f, StudioUi.muted))
        }

    private fun showEditorHome() {
        heading("편집기", "스크립트를 만들거나 기존 파일을 열어.")
        val create = StudioUi.panel(this, 18)
        create.addView(StudioUi.label(this, "새 스크립트", 16f, StudioUi.text, true))
        StudioUi.addGap(this, create, 6)
        create.addView(StudioUi.label(this, "언어를 선택하고 코드를 작성해 실행할 수 있어.", 12f, StudioUi.muted))
        StudioUi.addGap(this, create, 15)
        create.addView(StudioUi.action(this, "+ 스크립트 만들기", true) { openEditor(createNew = true) })
        contentHost.addView(create)
        StudioUi.addGap(this, contentHost, 12)
        contentHost.addView(StudioUi.action(this, "저장된 스크립트 열기") {
            val docs = repository.list()
            if (docs.isEmpty()) {
                android.widget.Toast.makeText(this, "저장된 스크립트가 없어.", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                val labels = docs.map { "${it.name}  ·  ${it.language.displayName}" }.toTypedArray()
                android.app.AlertDialog.Builder(this).setTitle("스크립트 열기").setItems(labels) { _, which ->
                    val d = docs[which]
                    openEditor(d.id, d.language.name, d.name)
                }.setNegativeButton("닫기", null).show()
            }
        })
    }

    private fun showConsole() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(StudioUi.label(this, "Console", 23f, StudioUi.text, true))
        titles.addView(StudioUi.label(this, "현재 세션의 실제 실행 기록", 12f, StudioUi.muted))
        header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(StudioUi.action(this, "로그 지우기") { StudioConsole.clear(); renderTab() })
        contentHost.addView(header)
        StudioUi.addGap(this, contentHost, 14)

        val entries = StudioConsole.snapshot()
        var selectedLevel = "ALL"
        val rows = mutableListOf<Pair<View, StudioConsoleEntry>>()
        val stream = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun applyLevel() {
            rows.forEach { (view, entry) ->
                view.visibility = if (selectedLevel == "ALL" || entry.level == selectedLevel) View.VISIBLE else View.GONE
            }
        }
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("ALL" to "전체", "INFO" to "INFO", "WARN" to "WARN", "ERR" to "ERROR").forEach { (level, label) ->
            val chip = StudioUi.action(this, label, level == selectedLevel) {
                selectedLevel = level
                for (i in 0 until filters.childCount) {
                    val child = filters.getChildAt(i)
                    if (child is TextView) {
                        child.background = StudioUi.shape(this, StudioUi.surfaceRaised, 7, StudioUi.border)
                        child.setTextColor(StudioUi.text)
                    }
                    if (child.tag == level && child is TextView) {
                        child.background = StudioUi.shape(this, StudioUi.selectedSurface, 7, StudioUi.accent)
                        child.setTextColor(StudioUi.accent)
                    }
                }
                applyLevel()
            }
            chip.tag = level
            chip.textSize = 10f
            chip.minHeight = StudioUi.dp(this, 36)
            if (level == selectedLevel) {
                chip.background = StudioUi.shape(this, StudioUi.selectedSurface, 7, StudioUi.accent)
                chip.setTextColor(StudioUi.accent)
            }
            filters.addView(chip, LinearLayout.LayoutParams(0, -2, 1f))
            if (level != "ERR") StudioUi.addRowGap(this, filters, 5)
        }
        contentHost.addView(filters)
        StudioUi.addGap(this, contentHost, 12)

        if (entries.isEmpty()) {
            val empty = StudioUi.panel(this, 18)
            empty.addView(StudioUi.label(this, "로그: 아직 없음", 14f, StudioUi.text, true))
            StudioUi.addGap(this, empty, 5)
            empty.addView(StudioUi.label(this, "스크립트를 실행하면 실제 출력과 오류가 여기에 표시돼.", 12f, StudioUi.muted))
            stream.addView(empty)
        } else {
            entries.forEach { entry ->
                val color = when (entry.level) {
                    "ERR" -> StudioUi.red
                    "WARN" -> StudioUi.amber
                    else -> StudioUi.accent
                }
                val line = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 10),
                        StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 10))
                    background = StudioUi.shape(this@MainActivity, StudioUi.surface, 8, StudioUi.border)
                }
                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                meta.addView(StudioUi.chip(this, entry.level, color))
                meta.addView(StudioUi.label(this, entry.timestamp, 10f, StudioUi.muted),
                    LinearLayout.LayoutParams(-2, -2).apply { leftMargin = StudioUi.dp(this@MainActivity, 8) })
                line.addView(meta)
                StudioUi.addGap(this, line, 7)
                val message = StudioUi.label(this, entry.message, 12f, StudioUi.text)
                message.typeface = StudioUi.mono()
                line.addView(message)
                stream.addView(line, StudioUi.margin(this, bottom = 7))
                rows.add(line to entry)
            }
        }
        contentHost.addView(stream)
        applyLevel()
        StudioUi.addGap(this, contentHost, 8)
        contentHost.addView(StudioUi.label(this, "세션 기록 · ${entries.size}개", 11f, StudioUi.muted))
    }

    private fun showSettings() {
        heading("설정", "기기 권한과 개발 환경")
        val permission = StudioUi.panel(this, 16)
        permission.addView(StudioUi.label(this, "알림 접근 권한", 15f, StudioUi.text, true))
        StudioUi.addGap(this, permission, 7)
        val enabled = hasNotificationAccess()
        permission.addView(StudioUi.label(this,
            if (enabled) "허용됨 · 알림 이벤트 기능을 사용할 수 있어."
            else "꺼져 있음 · 알림 이벤트 기능을 사용할 때만 필요해.",
            12f, if (enabled) StudioUi.green else StudioUi.muted))
        StudioUi.addGap(this, permission, 13)
        permission.addView(StudioUi.action(this, "Android 권한 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        contentHost.addView(permission)
        StudioUi.addGap(this, contentHost, 12)
        val info = StudioUi.panel(this, 16)
        info.addView(StudioUi.label(this, "STUDIO 정보", 15f, StudioUi.text, true))
        StudioUi.addGap(this, info, 6)
        info.addView(StudioUi.label(this,
            "개발자 중심 자동화 작업공간. AI 연결은 선택 기능이며 이 화면에서 API 키를 설정하지 않아.",
            12f, StudioUi.muted))
        contentHost.addView(info)
    }

    private fun openEditor(id: String? = null, language: String? = null, name: String? = null, createNew: Boolean = false) {
        val target = Intent(this, ScriptStudioActivity::class.java)
        if (id != null) {
            target.putExtra("script_id", id)
            target.putExtra("script_language", language)
            target.putExtra("script_name", name)
        }
        if (createNew) target.putExtra("create_new", true)
        startActivity(target)
    }

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val component = ComponentName(this, StudioNotificationListener::class.java)
        return enabled.split(":").any { ComponentName.unflattenFromString(it) == component }
    }
}
