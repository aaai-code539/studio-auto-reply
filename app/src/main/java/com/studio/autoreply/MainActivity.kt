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

/** Developer workspace with separate Workspace, Editor, Console and Settings destinations. */
class MainActivity : Activity() {
    private lateinit var repository: ScriptRepository
    private lateinit var contentHost: LinearLayout
    private lateinit var tabs: List<TextView>
    private var selectedTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ScriptRepository(this)
        if (StudioPrefs.autoReply(this)) StudioPrefs.setAutoReply(this, false)
        window.statusBarColor = StudioUi.background
        window.navigationBarColor = StudioUi.surface
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0
        buildShell()
        renderTab()
        StudioConsole.info("STUDIO workspace opened")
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
            setPadding(StudioUi.dp(this@MainActivity, 18), StudioUi.dp(this@MainActivity, 14),
                StudioUi.dp(this@MainActivity, 18), StudioUi.dp(this@MainActivity, 12))
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(StudioUi.label(this, "STUDIO", 19f, StudioUi.text, true))
        brand.addView(StudioUi.label(this, "DEVELOPER WORKSPACE", 9f, StudioUi.muted, true))
        toolbar.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(StudioUi.chip(this, BuildConfig.CHANNEL_NAME.uppercase(), StudioUi.accent))
        root.addView(toolbar)
        root.addView(StudioUi.rule(this))

        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 16), StudioUi.dp(this@MainActivity, 16),
                StudioUi.dp(this@MainActivity, 16), StudioUi.dp(this@MainActivity, 12))
        }
        root.addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(StudioUi.dp(this@MainActivity, 6), StudioUi.dp(this@MainActivity, 5),
                StudioUi.dp(this@MainActivity, 6), StudioUi.dp(this@MainActivity, 5))
            background = StudioUi.shape(this@MainActivity, StudioUi.surface, 0)
        }
        tabs = listOf(
            navItem("▦", "Workspace", 0),
            navItem("</>", "Editor", 1),
            navItem("⌁", "Console", 2),
            navItem("⚙", "Settings", 3)
        )
        tabs.forEach { nav.addView(it, LinearLayout.LayoutParams(0, StudioUi.dp(this, 54), 1f)) }
        root.addView(nav)
        setContentView(root)
    }

    private fun navItem(symbol: String, label: String, index: Int): TextView =
        TextView(this).apply {
            text = "$symbol\n$label"
            textSize = 10f
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = StudioUi.monoBold()
            setLineSpacing(StudioUi.dp(this@MainActivity, 3).toFloat(), 1f)
            minHeight = StudioUi.dp(this@MainActivity, 48)
            isClickable = true
            isFocusable = true
            setOnClickListener { selectedTab = index; renderTab() }
        }

    private fun renderTab() {
        if (!::contentHost.isInitialized) return
        tabs.forEachIndexed { index, tab ->
            tab.setTextColor(if (selectedTab == index) StudioUi.accent else StudioUi.muted)
            tab.background = if (selectedTab == index)
                StudioUi.shape(this, StudioUi.selectedSurface, 9) else null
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
        contentHost.addView(StudioUi.label(this, title, 20f, StudioUi.text, true))
        if (subtitle != null) {
            StudioUi.addGap(this, contentHost, 4)
            contentHost.addView(StudioUi.label(this, subtitle, 11f, StudioUi.muted))
        }
        StudioUi.addGap(this, contentHost, 14)
    }

    private fun showWorkspace() {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(StudioUi.label(this, "Workspace", 20f, StudioUi.text, true))
        titleBlock.addView(StudioUi.label(this, "LOCAL PROJECTS", 9f, StudioUi.muted, true))
        top.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(StudioUi.action(this, "+ New Script", true) { openEditor(createNew = true) })
        contentHost.addView(top)
        StudioUi.addGap(this, contentHost, 16)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(StudioUi.action(this, "Open Editor") { selectedTab = 1; renderTab() },
            LinearLayout.LayoutParams(0, -2, 1f))
        StudioUi.addRowGap(this, actions, 8)
        actions.addView(StudioUi.action(this, "View Console") { selectedTab = 2; renderTab() },
            LinearLayout.LayoutParams(0, -2, 1f))
        contentHost.addView(actions)
        StudioUi.addGap(this, contentHost, 20)

        val documents = repository.list()
        contentHost.addView(StudioUi.label(this, "RECENT SCRIPTS", 10f, StudioUi.muted, true))
        StudioUi.addGap(this, contentHost, 8)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        if (documents.isEmpty()) {
            val empty = StudioUi.panel(this, 18)
            empty.addView(StudioUi.label(this, "No scripts yet", 14f, StudioUi.text, true))
            StudioUi.addGap(this, empty, 5)
            empty.addView(StudioUi.label(this, "Create a script to start building an automation.", 11f, StudioUi.muted))
            list.addView(empty, StudioUi.margin(this, top = 4))
        } else {
            documents.forEach { document ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 13),
                        StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 13))
                    background = StudioUi.shape(this@MainActivity, StudioUi.surface, 9, StudioUi.border)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openEditor(document.id, document.language.name, document.name) }
                }
                row.addView(StudioUi.fileGlyph(this, document.language.fileExtension))
                val detail = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(StudioUi.dp(this@MainActivity, 11), 0, 0, 0)
                }
                detail.addView(StudioUi.label(this, document.name, 13f, StudioUi.text, true))
                StudioUi.addGap(this, detail, 4)
                detail.addView(StudioUi.label(this,
                    "${document.language.displayName}  ·  .${document.language.fileExtension}  ·  ${StudioUi.relativeTime(document.updatedAt)}",
                    10f, StudioUi.muted))
                row.addView(detail, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(StudioUi.label(this, "›", 20f, StudioUi.muted))
                list.addView(row, StudioUi.margin(this, bottom = 7))
            }
        }
        contentHost.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun showEditorHome() {
        heading("Editor", "CREATE OR OPEN A LOCAL SCRIPT")
        val create = StudioUi.panel(this, 14)
        create.addView(StudioUi.label(this, "New script", 14f, StudioUi.text, true))
        StudioUi.addGap(this, create, 5)
        create.addView(StudioUi.label(this, "Choose a language and start with a blank file or a small starter template.", 11f, StudioUi.muted))
        StudioUi.addGap(this, create, 12)
        create.addView(StudioUi.action(this, "+ Create Script", true) { openEditor(createNew = true) })
        contentHost.addView(create)
        StudioUi.addGap(this, contentHost, 12)
        contentHost.addView(StudioUi.action(this, "Browse saved scripts") {
            val docs = repository.list()
            if (docs.isEmpty()) {
                StudioConsole.warn("No saved scripts to open")
                android.widget.Toast.makeText(this, "저장된 스크립트가 없습니다.", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                val labels = docs.map { "${it.name}  ·  ${it.language.displayName}" }.toTypedArray()
                android.app.AlertDialog.Builder(this).setTitle("Open script").setItems(labels) { _, which ->
                    val d = docs[which]
                    openEditor(d.id, d.language.name, d.name)
                }.setNegativeButton("Cancel", null).show()
            }
        })
    }

    private fun showConsole() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(StudioUi.label(this, "Console", 20f, StudioUi.text, true))
        titles.addView(StudioUi.label(this, "SESSION OUTPUT", 9f, StudioUi.muted, true))
        header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(StudioUi.action(this, "Clear") { StudioConsole.clear(); renderTab() })
        contentHost.addView(header)
        StudioUi.addGap(this, contentHost, 12)

        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filters.addView(StudioUi.chip(this, "ALL", StudioUi.accent))
        StudioUi.addRowGap(this, filters, 7)
        filters.addView(StudioUi.chip(this, "WARN", StudioUi.amber))
        StudioUi.addRowGap(this, filters, 7)
        filters.addView(StudioUi.chip(this, "ERR", StudioUi.red))
        contentHost.addView(filters)
        StudioUi.addGap(this, contentHost, 10)

        val terminal = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 12),
                StudioUi.dp(this@MainActivity, 12), StudioUi.dp(this@MainActivity, 12))
            background = StudioUi.shape(this@MainActivity, StudioUi.terminal, 5)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val entries = StudioConsole.snapshot()
        if (entries.isEmpty()) {
            lines.addView(StudioUi.label(this, "No console output in this session.", 11f, StudioUi.consoleText))
            lines.addView(StudioUi.label(this, "Run a script or call Bot.log() to send output here.", 10f, StudioUi.consoleMuted))
        } else {
            entries.forEach { entry ->
                val color = when (entry.level) {
                    "ERR" -> StudioUi.red
                    "WARN" -> StudioUi.amber
                    else -> StudioUi.consoleText
                }
                lines.addView(StudioUi.label(this,
                    "${entry.timestamp}  ${entry.level.padEnd(4)}  ${entry.message}",
                    10f, color))
                StudioUi.addGap(this, lines, 5)
            }
        }
        scroll.addView(lines)
        terminal.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        contentHost.addView(terminal, LinearLayout.LayoutParams(-1, 0, 1f))
        StudioUi.addGap(this, contentHost, 8)
        contentHost.addView(StudioUi.label(this, "SESSION BUFFER  ·  ${entries.size} ENTRIES", 9f, StudioUi.muted, true))
    }

    private fun showSettings() {
        heading("Settings", "DEVICE AND WORKSPACE")
        val permission = StudioUi.panel(this, 14)
        permission.addView(StudioUi.label(this, "Notification access", 14f, StudioUi.text, true))
        StudioUi.addGap(this, permission, 6)
        val enabled = hasNotificationAccess()
        permission.addView(StudioUi.label(this,
            if (enabled) "Enabled · available to notification event integrations."
            else "Disabled · only needed when using notification event integrations.",
            11f, if (enabled) StudioUi.green else StudioUi.muted))
        StudioUi.addGap(this, permission, 10)
        permission.addView(StudioUi.action(this, "Open Android permission settings") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        contentHost.addView(permission)
        StudioUi.addGap(this, contentHost, 10)
        val info = StudioUi.panel(this, 14)
        info.addView(StudioUi.label(this, "STUDIO", 14f, StudioUi.text, true))
        StudioUi.addGap(this, info, 5)
        info.addView(StudioUi.label(this, "Developer-first automation workspace. AI provider credentials are not configured in this client UI.", 11f, StudioUi.muted))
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