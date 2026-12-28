package com.studio.autoreply

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.Spannable
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap

private data class ConsoleEntry(val level: String, val message: String, val timestamp: String, val source: String)

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var automationToggleButton: Button
    private lateinit var provider: EditText
    private lateinit var endpoint: EditText
    private lateinit var model: EditText
    private lateinit var apiKey: EditText
    private lateinit var benchmarkButton: Button
    private lateinit var benchmarkStatus: TextView
    private lateinit var pageHost: FrameLayout
    private lateinit var bottomNavigation: StudioBottomNavigation
    private lateinit var scriptRepository: ScriptRepository
    private lateinit var scriptExecutionManager: ScriptExecutionManager
    private lateinit var consoleOutputView: TextView
    private lateinit var consoleLogList: LinearLayout
    private lateinit var consoleEmptyState: LinearLayout
    private lateinit var consoleFilterSummary: TextView
    private val consoleEntries = ArrayList<ConsoleEntry>()
    private var consoleActiveLevel = "ALL"
    private var consoleCleared = false
    private val COLOR_WARNING = 0xFFFBBF24.toInt()
    private lateinit var editorContent: EditText
    private lateinit var editorFileTitle: TextView
    private lateinit var editorLanguagePicker: Spinner
    private lateinit var editorFileList: LinearLayout
    private lateinit var editorExplorer: LinearLayout
    private lateinit var editorLineNumbers: TextView
    private lateinit var editorSaveStatus: TextView
    private lateinit var editorCursorStatus: TextView
    private lateinit var editorMiniConsole: TextView
    private var activeDocument: ScriptDocument? = null
    private val scriptValues = ConcurrentHashMap<String, String>()
    private val pages = LinkedHashMap<Int, View>()
    private var selectedPage = 0
    private val benchmarkExecutor = Executors.newSingleThreadExecutor()
    private var directAiChatPanel: DirectAiChatPanel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (StudioPrefs.autoReply(this) && !StudioPrefs.dataTransferConsent(this)) {
            StudioPrefs.setAutoReply(this, false)
        }
        scriptRepository = ScriptRepository(this)
        val runtimeRegistry = ScriptRuntimeRegistry().apply {
            register(RhinoJavaScriptRuntime())
        }
        scriptExecutionManager = ScriptExecutionManager(
            runtimeRegistry,
            object : StudioBotApi {
                override fun log(message: String) = Unit
                override fun reply(conversationId: String, message: String) {
                    throw UnsupportedOperationException(
                        "카카오톡 전송 어댑터는 아직 연결되지 않았습니다."
                    )
                }
                override fun getValue(key: String): String? = scriptValues[key]
                override fun putValue(key: String, value: String) {
                    require(key.length in 1..120) { "저장 키는 1~120자여야 합니다." }
                    require(value.length <= 4_000) { "저장 값은 4,000자를 초과할 수 없습니다." }
                    scriptValues[key] = value
                }
                override fun httpGet(url: String): String {
                    throw UnsupportedOperationException("스크립트 네트워크 API는 아직 연결되지 않았습니다.")
                }
                override fun httpPost(url: String, jsonBody: String): String {
                    throw UnsupportedOperationException("스크립트 네트워크 API는 아직 연결되지 않았습니다.")
                }
            }
        )
        selectedPage = if (hasCompletedIntroduction()) {
            savedInstanceState?.getInt(STATE_SELECTED_PAGE, PAGE_WORKSPACE) ?: PAGE_WORKSPACE
        } else {
            PAGE_INTRODUCTION
        }
        buildScreen()
        loadSettings()
        showPage(selectedPage)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_PAGE, selectedPage)
        super.onSaveInstanceState(outState)
    }

    private fun buildScreen() {
        window.statusBarColor = COLOR_BACKGROUND
        window.navigationBarColor = COLOR_SURFACE
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BACKGROUND)
            clipToPadding = false
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(
                0,
                insets.systemWindowInsetTop,
                0,
                insets.systemWindowInsetBottom
            )
            insets
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val sideInset = dp(if (resources.configuration.screenWidthDp >= 600) 28 else 16)
            setPadding(sideInset, dp(12), sideInset, dp(10))
            background = roundedBackground(COLOR_SURFACE, 18f)
        }
        header.addView(TextView(this).apply {
            text = "STUDIO"
            textSize = 21f
            setTextColor(COLOR_ACCENT)
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        header.addView(TextView(this).apply {
            text = "DEVELOPER WORKSPACE  ·  ${BuildConfig.VERSION_NAME}"
            textSize = 10f
            setTextColor(COLOR_MUTED)
            setPadding(0, dp(3), 0, 0)
        })
        root.addView(header, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        pageHost = FrameLayout(this)
        root.addView(pageHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        bottomNavigation = StudioBottomNavigation(this) { index -> showPage(index) }
        root.addView(bottomNavigation, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(68)
        ))
        setContentView(root)

        pages[0] = buildWorkspacePage()
        pages[1] = buildCreatePage()
        pages[2] = buildEditorPage()
        pages[3] = buildConsolePage()
        pages[4] = buildSettingsPage()
        pages[5] = buildIntroductionPage()
        applyPretendard(root)
    }

    private fun applyPretendard(view: View) {
        if (view is TextView) {
            // 코드 입력창과 콘솔은 고정폭 글꼴을 유지하고, 나머지 UI는 굵은 Pretendard로 통일합니다.
            val currentTypeface = view.typeface
            if (currentTypeface != android.graphics.Typeface.MONOSPACE) {
                view.typeface = resources.getFont(R.font.pretendard_bold)
                view.paint.isFakeBoldText = false
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                applyPretendard(view.getChildAt(index))
            }
        }
    }


    private fun buildIntroductionPage(): View {
        val content = pageContent()
        content.addView(section("STUDIO 소개"))
        content.addView(bodyText(
            "STUDIO는 Android에서 메신저 알림을 이벤트로 받아, 사용자가 직접 작성한 코드로 자동화 동작을 만드는 개발자 중심 스크립트 플랫폼입니다."
        ))
        content.addView(infoCard(
            "핵심 목적",
            "정해진 챗봇 기능을 사용하는 앱이 아닙니다. 사용자가 스크립트와 로직을 직접 설계하고, 필요한 자동화 동작을 자유롭게 구현하는 작업공간입니다."
        ))
        content.addView(section("주요 기능"))
        content.addView(infoCard(
            "워크스페이스",
            "프로젝트 생성과 코드 편집을 한곳에서 시작합니다. 별도의 만들기·에디터 하단 탭 없이 워크스페이스의 작업 흐름을 사용합니다."
        ))
        content.addView(infoCard(
            "스크립트 자동화",
            "STUDIO 이벤트 API로 메시지 이벤트를 구독하고 직접 작성한 스크립트를 실행할 수 있습니다."
        ))
        content.addView(infoCard(
            "다중 언어 편집",
            "여러 프로그래밍 언어의 파일을 만들고 편집할 수 있습니다. 현재 실제 로컬 실행 엔진은 JavaScript(Rhino)이며, 나머지 언어는 전용 실행 엔진이 연결되기 전까지 편집만 지원합니다."
        ))
        content.addView(infoCard(
            "메신저 알림 연동",
            "Android 알림 접근 권한을 사용합니다. 실제 답장은 메신저 알림에 인라인 텍스트 답장(RemoteInput) 액션이 제공되는 경우에만 가능합니다."
        ))
        content.addView(section("시작하기"))
        content.addView(actionButton("워크스페이스 열기") {
            getSharedPreferences(PREFS_ONBOARDING, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_INTRODUCTION_COMPLETED, true)
                .apply()
            showPage(PAGE_WORKSPACE)
        })
        content.addView(bodyText(
            "AI 자동 답장은 선택 기능입니다. 일반 스크립트 작성과 자동화에는 AI 공급자나 API 키가 필요하지 않습니다."
        ))
        return wrapPage(content)
    }

    private fun buildWorkspacePage(): View {
        val content = pageContent()
        content.addView(section("워크스페이스"))
        content.addView(bodyText("다양한 자동화 프로그램과 스크립트 프로젝트를 개발하는 STUDIO 작업공간입니다."))

        content.addView(section("AI 직접 질문"))
        content.addView(bodyText("상대방의 메시지를 기다리지 않고 여기서 직접 질문할 수 있습니다. 답변은 STUDIO 안에 표시되며 채팅방으로 전송되지 않습니다."))
        directAiChatPanel = DirectAiChatPanel(this)
        content.addView(directAiChatPanel!!.view)

        content.addView(section("실행 상태"))
        status = bodyText("")
        status.setPadding(dp(14), dp(14), dp(14), dp(14))
        status.background = roundedBackground(COLOR_CARD, 16f)
        content.addView(status)

        content.addView(section("빠른 작업"))
        content.addView(actionButton("새 스크립트 만들기") { showPage(1) })
        content.addView(actionButton("스크립트 편집기 열기") { showPage(2) })
        content.addView(actionButton("카카오톡 알림 연동 권한") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        content.addView(bodyText(
            "알림 권한은 카카오톡 알림 이벤트를 사용하는 프로젝트에만 필요합니다. 일반 스크립트, RPG 로직, 파일 편집에는 AI 공급자나 API 키가 필요하지 않습니다."
        ))

        content.addView(section("코드 중심 자동화"))
        content.addView(infoCard(
            "사용자 스크립트가 동작을 결정합니다",
            "STUDIO는 고정 테스트 명령이나 자동 응답 규칙을 기본 제공하지 않습니다. 메시지 이벤트 처리, 명령어 규칙, 응답 내용은 에디터에서 직접 작성한 스크립트가 결정합니다. 기본 예제나 내장 응답이 사용자 코드를 가로채지 않습니다."
        ))
        content.addView(actionButton("코드로 자동화 만들기") { showPage(1) })
        content.addView(actionButton("내 스크립트 편집하기") { showPage(2) })

        content.addView(section("STUDIO 이벤트 자동화"))
        content.addView(infoCard(
            "자체 이벤트 API",
            "Studio.on(\"message\", handler)로 이벤트를 구독하고 event.reply()로 현재 대화에 응답합니다. 명령어 이벤트와 로그도 STUDIO API로 제공합니다."
        ))
        content.addView(bodyText(
            "현재 연결된 이벤트 소스는 Android 알림 기반 카카오톡 메시지입니다. 카카오톡은 STUDIO의 여러 연동 어댑터 중 하나이며, 알림에 답장 액션이 제공될 때만 메시지를 전송할 수 있습니다."
        ))
        automationToggleButton = actionButton("스크립트 자동화 켜기") { toggleAutomation() }
        content.addView(automationToggleButton)

        content.addView(section("자동화 도구"))
        content.addView(infoCard(
            "스크립트 유틸리티",
            "자동화 스크립트를 만들고 편집한 뒤 실행할 수 있습니다. 실행 결과와 오류 기록은 콘솔에서 확인합니다."
        ))
        content.addView(actionButton("자동화 스크립트 만들기") { showPage(1) })
        content.addView(actionButton("실행 로그 및 오류 확인") { showPage(3) })

        content.addView(section("프로젝트 구성"))
        content.addView(infoCard(
            "메신저 연동",
            "Android 알림 리스너와 RemoteInput 답장 액션을 사용합니다. 알림 이벤트로 스크립트를 실행합니다. 실제 답장은 카카오톡 알림에 RemoteInput 답장 액션이 제공될 때만 가능합니다."
        ))
        content.addView(infoCard(
            "스크립트 작업공간",
            "앱 전용 저장공간에 스크립트 파일을 보관합니다. 에디터 탭에서 저장된 파일을 확인할 수 있습니다."
        ))
        return wrapPage(content)
    }

    private fun buildCreatePage(): View {
        val content = pageContent()
        content.addView(section("새 프로젝트 만들기"))
        content.addView(bodyText("언어와 템플릿을 선택해 로컬 프로젝트를 생성합니다."))

        content.addView(section("1. 언어 선택"))
        val runtimeNote = bodyText("JavaScript · Rhino 로컬 실행 지원").apply {
            setTextColor(COLOR_ACCENT)
        }
        content.addView(runtimeNote)

        var selectedLanguage = ScriptLanguage.JAVASCRIPT
        var selectedTemplate = "none"
        val languageButtons = LinkedHashMap<ScriptLanguage, Button>()
        val languageGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val languages = listOf(
            ScriptLanguage.JAVASCRIPT, ScriptLanguage.TYPESCRIPT,
            ScriptLanguage.PYTHON, ScriptLanguage.KOTLIN,
            ScriptLanguage.JAVA, ScriptLanguage.LUA,
            ScriptLanguage.C, ScriptLanguage.CPP,
            ScriptLanguage.CSHARP, ScriptLanguage.GO,
            ScriptLanguage.RUST
        )
        languages.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { language ->
                val button = Button(this).apply {
                    text = language.displayName + if (language == ScriptLanguage.JAVASCRIPT) "  · 실행" else "  · 편집"
                    textSize = 12f
                    isAllCaps = false
                    minHeight = dp(48)
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    setOnClickListener {
                        selectedLanguage = language
                        languageButtons.forEach { (item, view) ->
                            view.background = roundedBackground(
                                if (item == selectedLanguage) COLOR_ACCENT else COLOR_CARD, 10f
                            )
                            view.setTextColor(if (item == selectedLanguage) COLOR_BACKGROUND else COLOR_TEXT)
                    }
                        runtimeNote.text = if (language == ScriptLanguage.JAVASCRIPT) {
                            "로컬 실행 지원 · Rhino"
                        } else {
                            "편집 전용 · 전용 실행 엔진 미연결"
                        }
                        runtimeNote.setTextColor(if (language == ScriptLanguage.JAVASCRIPT) COLOR_ACCENT else COLOR_MUTED)
                    }
                }
                languageButtons[language] = button
                row.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    marginEnd = dp(6)
                    bottomMargin = dp(6)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(48), 1f))
            languageGrid.addView(row)
        }
        languageButtons.forEach { (language, button) ->
            button.background = roundedBackground(if (language == selectedLanguage) COLOR_ACCENT else COLOR_CARD, 10f)
            button.setTextColor(if (language == selectedLanguage) COLOR_BACKGROUND else COLOR_TEXT)
        }
        content.addView(languageGrid)

        content.addView(section("2. STUDIO API"))
        content.addView(infoCard(
            "이벤트 구독",
            "Studio.on(\"message\", function(event) { ... })로 이벤트를 구독합니다. event.content, event.sender, event.room, event.isGroup, event.reply()를 사용할 수 있습니다."
        ))
        content.addView(infoCard(
            "명령어와 로그",
            "Studio.setCommandPrefix(\"!\")로 명령어 접두사를 설정하고 Studio.on(\"command\", handler)로 처리합니다. Studio.log()로 콘솔에 기록합니다."
        ))
        content.addView(bodyText(
            "현재 메시지 이벤트는 카카오톡 알림 어댑터를 통해 들어옵니다. 다른 플랫폼과 이벤트 소스는 별도 어댑터로 추가할 수 있습니다."
        ))

        content.addView(section("3. 프로젝트 템플릿 선택"))
        val templateButtons = LinkedHashMap<String, Button>()
        val nameInput = field("프로젝트 이름").apply {
            setText("new-project")
            setSingleLine(true)
        }
        val templatePreview = infoCard(
            "선택한 템플릿 · 일반 프로젝트",
            "API를 사용하지 않는 독립 프로젝트입니다."
        )
        val templateDescriptions = listOf(
            "none" to "일반 프로젝트 · API 없음",
            "event-script" to "STUDIO 이벤트 스크립트",
            "introduction" to "프로젝트 소개 문서"
        )
        fun renderTemplateSelection() {
            templateButtons.forEach { (key, view) ->
                view.background = roundedBackground(
                    if (key == selectedTemplate) COLOR_ACCENT else COLOR_CARD, 12f
                )
                view.setTextColor(if (key == selectedTemplate) COLOR_BACKGROUND else COLOR_TEXT)
            }
            val description = when (selectedTemplate) {
                "none" -> "API 연결 없이 독립적인 스크립트와 로직을 작성하는 일반 프로젝트입니다."
                "event-script" -> "STUDIO 자체 이벤트 API를 사용하는 메시지 자동화 예제입니다."
                "introduction" -> "프로젝트 목적, 사용 방법, 스크립트 설명을 작성하는 소개 문서를 생성합니다."
                else -> "일반 STUDIO JavaScript 프로젝트입니다."
            }
            val title = when (selectedTemplate) {
                "none" -> "선택됨 · 일반 프로젝트 (API 없음)"
                "event-script" -> "선택됨 · 이벤트 스크립트"
                "introduction" -> "선택됨 · 프로젝트 소개 문서"
                else -> "선택됨 · 일반 프로젝트"
            }
            (templatePreview.getChildAt(0) as TextView).text = title
            (templatePreview.getChildAt(1) as TextView).text = description
            nameInput.setText(when (selectedTemplate) {
                "none" -> "new-project"
                "introduction" -> "project-introduction"
                "event-script" -> "studio-event-script"
                else -> "studio-script"
            })
        }
        templateDescriptions.forEach { (template, label) ->
            val button = actionButton(label) {
                selectedTemplate = template
                renderTemplateSelection()
            }
            templateButtons[template] = button
            content.addView(button)
        }
        content.addView(actionButton("템플릿 선택 해제 · 일반 프로젝트로 전환") {
            selectedTemplate = "none"
            renderTemplateSelection()
            Toast.makeText(this, "API 템플릿 선택을 해제했습니다.", Toast.LENGTH_SHORT).show()
        })
        content.addView(templatePreview)
        renderTemplateSelection()

        content.addView(section("3. 프로젝트 이름"))
        content.addView(nameInput)

        content.addView(actionButton("프로젝트 생성하기") {
            val name = nameInput.text.toString().trim()
            if (name.isBlank()) {
                nameInput.error = "프로젝트 이름을 입력하세요."
                return@actionButton
            }
            val template = when (selectedTemplate) {
                "none" -> when (selectedLanguage) {
                    ScriptLanguage.JAVASCRIPT -> "// STUDIO 일반 프로젝트 · API 미사용\n// 필요한 로직을 여기에 작성하세요.\n"
                    ScriptLanguage.PYTHON -> "# STUDIO 일반 프로젝트 · API 미사용\n# 필요한 로직을 여기에 작성하세요.\n"
                    ScriptLanguage.SQL -> "-- STUDIO 일반 프로젝트 · API 미사용\n"
                    ScriptLanguage.HTML -> "<!doctype html>\n<html lang=\"ko\">\n<head><meta charset=\"utf-8\"></head>\n<body></body>\n</html>\n"
                    ScriptLanguage.CSS -> "/* STUDIO 일반 프로젝트 · API 미사용 */\n"
                    else -> "// STUDIO 일반 프로젝트 · API 미사용\n"
                }
                "introduction" -> when (selectedLanguage) {
                    ScriptLanguage.JAVASCRIPT -> """// STUDIO 프로젝트 소개
// 프로젝트 목적:
// 주요 기능:
// 실행 방법:
// 사용 API:
// 주의 사항:
//
// 스크립트 설명은 아래에 자유롭게 작성하세요.
"""
                    else -> "// STUDIO 프로젝트 소개\\n// 프로젝트 목적 / 주요 기능 / 실행 방법 / 스크립트 설명\\n"
                }
                "event-script" -> when (selectedLanguage) {
                    ScriptLanguage.JAVASCRIPT -> """// STUDIO 이벤트 스크립트 · Rhino ES5
Studio.on("message", function(event) {
    Studio.log(event.sender + ": " + event.content);
});
"""
                    else -> "// STUDIO 이벤트 API 실행은 JavaScript 런타임에서 지원합니다.\\n"
                }
                else -> when (selectedLanguage) {
                    ScriptLanguage.JAVASCRIPT -> """// STUDIO JavaScript
Studio.log("스크립트가 시작되었습니다.");
"""
                    ScriptLanguage.TYPESCRIPT -> "// STUDIO TypeScript\\nfunction onMessage(message: string): void {\\n    // 메시지 처리 로직\\n}\\n"
                    ScriptLanguage.PYTHON -> "# STUDIO Python\\ndef on_message(message):\\n    pass\\n"
                    ScriptLanguage.HTML -> "<!doctype html>\\n<html lang=\\\"ko\\\">\\n<head><meta charset=\\\"utf-8\\\"></head>\\n<body></body>\\n</html>\\n"
                    ScriptLanguage.CSS -> "/* STUDIO CSS */\\n"
                    ScriptLanguage.SQL -> "-- STUDIO SQL\\n"
                    else -> "// $selectedLanguage template\\n"
                }
            }
            try {
                val document = scriptRepository.create(name, selectedLanguage, template)
                Toast.makeText(this, "${document.name} 프로젝트를 만들었습니다.", Toast.LENGTH_SHORT).show()
                showPage(2)
                openScript(document.id, document.language, document.name)
            } catch (error: Exception) {
                showError("프로젝트 생성 실패", error)
            }
        })
        content.addView(bodyText(
            "실행 엔진: JavaScript(Rhino)만 지원합니다. 다른 언어는 파일 생성과 편집이 가능하며, 실행에는 별도 런타임이 필요합니다."
        ))
        return wrapPage(content)
    }

    private fun buildEditorPage(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B1020.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        fun editorTool(label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(if (primary) 0xFFFFFFFF.toInt() else 0xFFD7DEEA.toInt())
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundedBackground(if (primary) 0xFF5865F2.toInt() else 0xFF1B2638.toInt(), 10f)
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(editorTool("‹") { showPage(0) }, LinearLayout.LayoutParams(dp(42), dp(42)))
        toolbar.addView(editorTool("파일") {
            editorExplorer.visibility =
                if (editorExplorer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }, LinearLayout.LayoutParams(dp(54), dp(42)).apply { marginStart = dp(6) })

        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(4), 0)
        }
        editorFileTitle = TextView(this).apply {
            text = "새 JavaScript 스크립트"
            textSize = 13f
            setTextColor(0xFFF1F5F9.toInt())
            typeface = android.graphics.Typeface.MONOSPACE
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        titleColumn.addView(editorFileTitle)
        editorLanguagePicker = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ScriptLanguage.values().map { it.displayName }
            )
            setPadding(0, 0, 0, 0)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long
                ) {
                    // 문서가 없으면 언어 선택만 반영하고 바로 코딩할 수 있게 한다.
                    if (activeDocument == null && ::editorContent.isInitialized) {
                        val language = ScriptLanguage.values().getOrNull(position) ?: ScriptLanguage.JAVASCRIPT
                        editorFileTitle.text = "새 ${language.displayName} 스크립트"
                        editorContent.hint = "${language.displayName} 코드를 여기에 직접 작성하세요"
                        updateEditorStatus(false)
                    }
                    refreshScriptList(root)
                }
            }
        }
        titleColumn.addView(editorLanguagePicker)
        toolbar.addView(titleColumn, LinearLayout.LayoutParams(0, dp(48), 1f))

        toolbar.addView(editorTool("저장") { saveActiveScript() }, LinearLayout.LayoutParams(dp(58), dp(42)))
        toolbar.addView(editorTool("실행", true) { runActiveScript() }, LinearLayout.LayoutParams(dp(62), dp(42)).apply {
            marginStart = dp(6)
        })
        root.addView(toolbar)
        root.addView(editorTool("현재 JavaScript를 이벤트 자동화에 연결") {
            activateAutomationScript()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply {
            topMargin = dp(7)
        })

        editorExplorer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedBackground(0xFF151F30.toInt(), 14f)
        }
        editorExplorer.addView(TextView(this).apply {
            text = "프로젝트 파일"
            textSize = 11f
            setTextColor(0xFF9AAAC0.toInt())
        })
        editorFileList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        editorExplorer.addView(editorFileList)
        editorExplorer.addView(editorTool("파일 목록 새로고침") { refreshScriptList(root) })
        root.addView(editorExplorer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) })

        val editorArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBackground(0xFF111B2B.toInt(), 14f)
        }
        editorLineNumbers = TextView(this).apply {
            text = "1"
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFF71839D.toInt())
            gravity = Gravity.TOP or Gravity.END
            setPadding(dp(10), dp(14), dp(10), dp(12))
            setBackgroundColor(0xFF0D1727.toInt())
        }
        editorArea.addView(editorLineNumbers, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        editorContent = EditText(this).apply {
            setText("")
            gravity = Gravity.TOP or Gravity.START
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFE2E8F0.toInt())
            setHintTextColor(0xFF71839D.toInt())
            hint = "JavaScript 코드를 여기에 직접 작성하세요"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(true)
            setPadding(dp(12), dp(14), dp(12), dp(12))
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            isEnabled = true
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateEditorLineNumbers()
                    applyEditorSyntaxHighlighting()
                    if (activeDocument != null) updateEditorStatus(true)
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == android.view.KeyEvent.KEYCODE_TAB &&
                    event.action == android.view.KeyEvent.ACTION_DOWN && isEnabled
                ) {
                    val start = selectionStart.coerceAtLeast(0)
                    val end = selectionEnd.coerceAtLeast(start)
                    text?.replace(start, end, "  ")
                    setSelection(start + 2)
                    updateEditorStatus(activeDocument != null)
                    true
                } else {
                    if (event.action == android.view.KeyEvent.ACTION_UP) {
                        updateEditorStatus(activeDocument != null)
                    }
                    false
                }
            }
            setOnClickListener { updateEditorStatus(activeDocument != null) }
            setOnFocusChangeListener { _, _ -> updateEditorStatus(activeDocument != null) }
        }
        editorArea.addView(editorContent, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        root.addView(editorArea, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(8) })

        val statusStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(0xFF151F30.toInt())
        }
        editorCursorStatus = TextView(this).apply {
            text = "Ln 1 · 2 Spaces"
            textSize = 10f
            setTextColor(COLOR_MUTED)
        }
        statusStrip.addView(editorCursorStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        editorSaveStatus = TextView(this).apply {
            text = "저장됨"
            textSize = 10f
            setTextColor(COLOR_MUTED)
        }
        statusStrip.addView(editorSaveStatus)
        root.addView(statusStrip)

        val consoleHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(12), dp(2), dp(8))
        }
        consoleHeader.addView(TextView(this).apply {
            text = "TERMINAL  /  콘솔 출력"
            textSize = 10f
            setTextColor(0xFF9EAECA.toInt())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        consoleHeader.addView(editorTool("지우기") {
            editorMiniConsole.text = "실행 기록 없음"
        }, LinearLayout.LayoutParams(dp(58), dp(34)))
        root.addView(consoleHeader)
        editorMiniConsole = TextView(this).apply {
            text = "새 JavaScript 편집기 준비 완료 · 코드를 바로 작성하세요."
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            maxLines = 4
            background = roundedBackground(0xFF111B2B.toInt(), 12f)
        }
        root.addView(editorMiniConsole, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(76)
        ))

        refreshScriptList(root)
        updateEditorLineNumbers()
        updateEditorStatus(false)
        return root
    }

    private fun updateEditorLineNumbers() {
        if (!::editorContent.isInitialized || !::editorLineNumbers.isInitialized) return
        val lineCount = editorContent.text.toString().count { it == '\n' } + 1
        editorLineNumbers.text = (1..lineCount).joinToString("\n")
    }

    private fun applyEditorSyntaxHighlighting() {
        if (!::editorContent.isInitialized) return
        val editable = editorContent.text ?: return
        if (editable.length > MAX_HIGHLIGHT_CHARACTERS) return

        val source = editable.toString()
        val patterns = listOf(
            Regex("//[^\\n]*|#[^\\n]*") to 0xFF8995A7.toInt(),
            Regex("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'") to 0xFF34D399.toInt(),
            Regex("\\b(const|let|var|function|return|if|else|for|while|class|new|this|try|catch|throw|true|false|null|undefined)\\b") to COLOR_ACCENT,
            Regex("\\b\\d+(?:\\.\\d+)?\\b") to 0xFFFBBF24.toInt()
        )

        val cursor = editorContent.selectionStart.coerceIn(0, editable.length)
        editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
            .forEach { editable.removeSpan(it) }

        patterns.forEach { (pattern, color) ->
            pattern.findAll(source).forEach { match ->
                editable.setSpan(
                    ForegroundColorSpan(color),
                    match.range.first,
                    match.range.last + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        editorContent.setSelection(cursor.coerceAtMost(editable.length))
    }

    private fun updateEditorStatus(dirty: Boolean) {
        if (::editorSaveStatus.isInitialized) {
            editorSaveStatus.text = if (dirty) "● 수정됨 · 미저장" else "저장됨"
            editorSaveStatus.setTextColor(if (dirty) COLOR_WARNING else COLOR_MUTED)
        }
        if (::editorFileTitle.isInitialized && activeDocument != null) {
            val suffix = if (dirty) "  ●" else ""
            editorFileTitle.text =
                "${activeDocument!!.name}.${activeDocument!!.language.fileExtension}$suffix"
        }
        if (::editorCursorStatus.isInitialized && ::editorContent.isInitialized) {
            val cursor = editorContent.selectionStart.coerceAtLeast(0)
            val beforeCursor = editorContent.text.toString().take(cursor)
            val line = beforeCursor.count { it == '\n' } + 1
            val column = beforeCursor.length - (beforeCursor.lastIndexOf('\n') + 1) + 1
            editorCursorStatus.text = "Ln $line, Col $column · 2 Spaces"
        }
    }

    private fun refreshScriptList(content: LinearLayout) {
        if (!::editorFileList.isInitialized) return
        editorFileList.removeAllViews()
        val selectedLanguage = ScriptLanguage.values().getOrNull(
            if (::editorLanguagePicker.isInitialized) editorLanguagePicker.selectedItemPosition else 0
        ) ?: ScriptLanguage.JAVASCRIPT
        val documents = try {
            scriptRepository.list().filter { it.language == selectedLanguage }
        } catch (error: Exception) {
            editorFileList.addView(bodyText("파일 목록 오류: ${error.message ?: "알 수 없는 오류"}"))
            return
        }
        if (documents.isEmpty()) {
            editorFileList.addView(bodyText("${selectedLanguage.displayName} 파일이 없습니다. '만들기' 탭에서 생성하세요."))
            return
        }
        documents.forEach { document ->
            editorFileList.addView(actionButton("${document.name}.${document.language.fileExtension}") {
                openScript(document.id, document.language, document.name)
            })
        }
    }

    private fun saveActiveScript() {
        val document = activeDocument
        if (document == null) {
            promptNewScriptName { name ->
                try {
                    val language = ScriptLanguage.values().getOrNull(editorLanguagePicker.selectedItemPosition)
                        ?: ScriptLanguage.JAVASCRIPT
                    activeDocument = scriptRepository.create(name, language, editorContent.text.toString())
                    editorFileTitle.text = "\${activeDocument!!.name}.\${language.fileExtension}"
                    updateEditorStatus(false)
                    refreshScriptList(pages[2] as? LinearLayout ?: return@promptNewScriptName)
                    Toast.makeText(this, "스크립트를 저장했습니다.", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    showError("저장 실패", error)
                }
            }
            return
        }
        try {
            activeDocument = scriptRepository.save(document.copy(content = editorContent.text.toString()))
            updateEditorStatus(false)
            Toast.makeText(this, "저장했습니다.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            showError("저장 실패", error)
        }
    }

    private fun promptNewScriptName(onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setSingleLine(true)
            setText("my-script")
            selectAll()
            hint = "스크립트 이름"
        }
        AlertDialog.Builder(this)
            .setTitle("스크립트 저장")
            .setMessage("현재 에디터의 코드를 새 스크립트로 저장합니다.")
            .setView(input)
            .setNegativeButton("취소", null)
            .setPositiveButton("저장") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(this, "스크립트 이름을 입력하세요.", Toast.LENGTH_SHORT).show()
                } else {
                    onName(name)
                }
            }
            .show()
    }

    private fun toggleAutomation() {
        if (StudioPrefs.automationEnabled(this)) {
            StudioPrefs.setAutomationEnabled(this, false)
            refreshStatus()
            Toast.makeText(this, "스크립트 자동화를 중지했습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        if (!hasNotificationAccess()) {
            Toast.makeText(this, "이벤트 자동화를 사용하려면 카카오톡 알림 접근 권한이 필요합니다.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }

        val scriptId = StudioPrefs.activeScriptId(this)
        if (scriptId.isNullOrBlank()) {
            Toast.makeText(this, "먼저 JavaScript 스크립트를 저장하고 이벤트 자동화에 연결하세요.", Toast.LENGTH_LONG).show()
            showPage(2)
            return
        }

        try {
            scriptRepository.read(scriptId, ScriptLanguage.JAVASCRIPT, scriptId)
            StudioPrefs.setAutomationEnabled(this, true)
            refreshStatus()
            Toast.makeText(this, "STUDIO 이벤트 자동화를 시작했습니다.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            StudioPrefs.setAutomationEnabled(this, false)
            refreshStatus()
            showError("스크립트 자동화 실패", error)
        }
    }

    private fun activateAutomationScript() {
        val language = ScriptLanguage.values().getOrNull(editorLanguagePicker.selectedItemPosition)
            ?: ScriptLanguage.JAVASCRIPT
        if (language != ScriptLanguage.JAVASCRIPT ||
            activeDocument?.language?.let { it != ScriptLanguage.JAVASCRIPT } == true
        ) {
            Toast.makeText(this, "현재 이벤트 런타임은 JavaScript만 지원합니다.", Toast.LENGTH_LONG).show()
            return
        }
        val activate: (ScriptDocument) -> Unit = { document ->
            try {
                val saved = scriptRepository.save(document.copy(content = editorContent.text.toString()))
                activeDocument = saved
                StudioPrefs.setActiveScriptId(this, saved.id)
                updateEditorStatus(false)
                refreshStatus()
                editorMiniConsole.text = "STUDIO 이벤트 스크립트 연결 완료"
                Toast.makeText(this, "현재 JavaScript 코드를 이벤트 자동화 스크립트로 연결했습니다.", Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                showError("자동화 연결 실패", error)
            }
        }
        val current = activeDocument
        if (current != null) {
            activate(current)
        } else {
            promptNewScriptName { name ->
                try {
                    val created = scriptRepository.create(name, ScriptLanguage.JAVASCRIPT, editorContent.text.toString())
                    activate(created)
                } catch (error: Exception) {
                    showError("자동화 연결 실패", error)
                }
            }
        }
    }

    private fun runActiveScript() {
        val document = activeDocument
        if (document == null) {
            promptNewScriptName { name ->
                try {
                    val language = ScriptLanguage.values().getOrNull(editorLanguagePicker.selectedItemPosition)
                        ?: ScriptLanguage.JAVASCRIPT
                    val saved = scriptRepository.create(name, language, editorContent.text.toString())
                    activeDocument = saved
                    updateEditorStatus(false)
                    executeScript(saved)
                } catch (error: Exception) {
                    showError("실행 준비 실패", error)
                }
            }
            return
        }
        try {
            val saved = scriptRepository.save(document.copy(content = editorContent.text.toString()))
            activeDocument = saved
            updateEditorStatus(false)
            executeScript(saved)
        } catch (error: Exception) {
            showError("실행 준비 실패", error)
        }
    }

    private fun openScript(id: String, language: ScriptLanguage, name: String) {
        try {
            val document = scriptRepository.read(id, language, name)
            activeDocument = document
            editorLanguagePicker.setSelection(ScriptLanguage.values().indexOf(language))
            editorFileTitle.text = "${document.name}.${language.fileExtension}  ·  ${language.displayName}"
            editorContent.setText(document.content)
            editorContent.isEnabled = true
            editorContent.setSelection(editorContent.text.length)
            updateEditorLineNumbers()
            applyEditorSyntaxHighlighting()
            updateEditorStatus(false)
            showPage(2)
        } catch (error: Exception) {
            showError("파일 열기 실패", error)
        }
    }
    private fun buildConsolePage(): View {
        val content = pageContent()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(section("콘솔 로그"))
        heading.addView(bodyText("실행 기록과 오류를 확인합니다."))
        header.addView(heading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(actionButton("복사") { copyConsoleLogs() }, LinearLayout.LayoutParams(dp(76), dp(42)))
        header.addView(actionButton("지우기") { consoleCleared = true; renderConsoleLogs() }, LinearLayout.LayoutParams(dp(76), dp(42)).apply { marginStart = dp(6) })
        content.addView(header)
        val filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("ALL" to "전체", "INFO" to "로그", "WARN" to "경고", "ERROR" to "오류").forEach { (level, label) ->
            filters.addView(actionButton(label) { consoleActiveLevel = level; renderConsoleLogs() }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) })
        }
        content.addView(filters)
        consoleFilterSummary = bodyText("")
        content.addView(consoleFilterSummary)
        consoleLogList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(consoleLogList)
        consoleEmptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(24), dp(40), dp(24), dp(40)); background = roundedBackground(COLOR_CARD, 14f)
            addView(TextView(this@MainActivity).apply { text = "표시할 로그가 없습니다"; textSize = 16f; setTextColor(COLOR_TEXT); gravity = Gravity.CENTER })
            addView(bodyText("에디터에서 스크립트를 실행하면 로그가 여기에 기록됩니다.").apply { gravity = Gravity.CENTER })
            addView(actionButton("로그 다시 불러오기") { consoleCleared = false; renderConsoleLogs() })
        }
        content.addView(consoleEmptyState)
        content.addView(section("메신저 이벤트"))
        content.addView(infoCard("이벤트 처리", "현재 연결된 카카오톡 알림 이벤트와 자동 답장 처리 결과를 표시합니다. 전체 이벤트 기록은 별도 이벤트 브리지 연결이 필요합니다."))
        content.addView(actionButton("실행 상태 새로고침") { refreshStatus() })
        renderConsoleLogs()
        return wrapPage(content)
    }

    private fun appendConsoleLog(level: String, message: String, source: String = "STUDIO") {
        val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.KOREA).format(Date())
        consoleEntries.add(ConsoleEntry(level, message, timestamp, source))
        if (consoleEntries.size > MAX_CONSOLE_ENTRIES) consoleEntries.removeAt(0)
        consoleCleared = false
        if (::consoleLogList.isInitialized) renderConsoleLogs()
    }

    private fun renderConsoleLogs() {
        if (!::consoleLogList.isInitialized || !::consoleEmptyState.isInitialized) return
        consoleLogList.removeAllViews()
        val filtered = consoleEntries.filter { consoleActiveLevel == "ALL" || it.level == consoleActiveLevel }
        consoleFilterSummary.text = "전체 ${consoleEntries.size}개 · 현재 표시 ${if (consoleCleared) 0 else filtered.size}개"
        if (consoleCleared || filtered.isEmpty()) { consoleLogList.visibility = View.GONE; consoleEmptyState.visibility = View.VISIBLE; return }
        consoleLogList.visibility = View.VISIBLE; consoleEmptyState.visibility = View.GONE
        filtered.asReversed().forEach { entry ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundedBackground(if (entry.level == "ERROR") 0xFF382126.toInt() else COLOR_CARD, 10f)
            }
            val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            meta.addView(TextView(this).apply {
                text = entry.level; textSize = 10f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(when (entry.level) { "ERROR" -> 0xFFFF8A80.toInt(); "WARN" -> COLOR_WARNING; else -> 0xFF38BDF8.toInt() })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            meta.addView(TextView(this).apply { text = entry.timestamp; textSize = 10f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(COLOR_MUTED) })
            card.addView(meta)
            card.addView(TextView(this).apply { text = entry.message; textSize = 11f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(COLOR_TEXT); setPadding(0, dp(6), 0, 0) })
            card.addView(TextView(this).apply { text = entry.source; textSize = 9f; setTextColor(COLOR_MUTED); setPadding(0, dp(4), 0, 0) })
            consoleLogList.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(7) })
        }
    }

    private fun copyConsoleLogs() {
        val selected = consoleEntries.filter { !consoleCleared && (consoleActiveLevel == "ALL" || it.level == consoleActiveLevel) }
        if (selected.isEmpty()) { Toast.makeText(this, "복사할 로그가 없습니다.", Toast.LENGTH_SHORT).show(); return }
        val text = selected.joinToString("\n") { "${it.timestamp} [${it.level}] [${it.source}] ${it.message}" }
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("STUDIO console logs", text))
        Toast.makeText(this, "${selected.size}개 로그를 복사했습니다.", Toast.LENGTH_SHORT).show()
    }
    private fun executeScript(document: ScriptDocument) {
        val future = try {
            scriptExecutionManager.execute(document, 5_000L)
        } catch (error: Exception) {
            showError("실행할 수 없음", error)
            return
        }
        Toast.makeText(this, "${document.language.displayName} 실행을 시작했습니다.", Toast.LENGTH_SHORT).show()
        benchmarkExecutor.execute {
            val result = try {
                future.get()
            } catch (error: Exception) {
                ScriptExecutionResult(
                    success = false,
                    error = error.cause?.message ?: error.message ?: "실행 결과를 가져오지 못했습니다."
                )
            }
            runOnUiThread {
                val statusText = if (result.success) "성공" else "실패"
                val outputText = result.output.ifBlank { "(출력 없음)" }
                val renderedOutput = buildString {
                    append("[$statusText] ${document.name} · ${result.durationMillis}ms")
                    append("\n")
                    append(outputText)
                    if (!result.error.isNullOrBlank()) {
                        append("\n\n오류: ")
                        append(result.error)
                    }
                }
                val level = if (result.success) "INFO" else "ERROR"
                appendConsoleLog(level, renderedOutput, "${document.name}.${document.language.fileExtension}")
                if (::editorMiniConsole.isInitialized) editorMiniConsole.text = renderedOutput
            }
        }
    }

    private fun buildSettingsPage(): View {
        val content = pageContent()
        content.addView(section("개발 환경"))
        content.addView(bodyText(
            "STUDIO의 핵심은 스크립트와 메신저 자동화입니다. RPG, 출석체크, 입퇴장 감지, 공지 봇 등 AI가 필요 없는 프로젝트는 AI 공급자나 API 키를 설정하지 않고 개발할 수 있습니다."
        ))
        content.addView(infoCard(
            "AI는 선택 기능",
            "AI 공급자는 AI 자동 답장처럼 생성형 AI가 필요한 기능에서만 사용합니다. 사용하지 않는다면 아래 설정을 열거나 API 키를 등록할 필요가 없습니다."
        ))

        content.addView(section("선택적 통합"))
        content.addView(bodyText(
            "AI 자동 답장을 사용하려는 경우에만 설정하세요. 설정을 열지 않아도 일반 스크립트 개발과 메신저 이벤트 사용에는 영향이 없습니다."
        ))

        val aiSettings = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        aiSettings.addView(section("AI 공급자"))
        provider = field("Groq 또는 NVIDIA")
        aiSettings.addView(provider)
        endpoint = field("HTTPS API Endpoint")
        aiSettings.addView(endpoint)
        model = field("모델 ID")
        aiSettings.addView(model)
        apiKey = field("API Key").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        aiSettings.addView(apiKey)
        aiSettings.addView(actionButton("AI 연결 설정 저장") { saveSettings() })
        aiSettings.addView(actionButton("AI 자동 답장 켜기 / 끄기") { toggleAutoReply() })
        aiSettings.addView(bodyText(
            "이 스위치는 생성형 AI가 카카오톡 메시지에 답하는 기능만 제어합니다. 직접 만든 스크립트나 RPG·출석·입퇴장 자동화와는 별개입니다."
        ))

        aiSettings.addView(section("AI 속도 진단"))
        aiSettings.addView(bodyText(
            "저장된 공급자와 모델로 테스트 요청 3회를 순차 실행합니다. 실제 카카오톡 답장은 보내지 않습니다. API 사용량이 발생할 수 있습니다."
        ))
        benchmarkButton = actionButton("저장된 설정으로 3회 속도 측정") { runBenchmark() }
        aiSettings.addView(benchmarkButton)
        benchmarkStatus = bodyText("측정 기록 없음")
        aiSettings.addView(benchmarkStatus)

        aiSettings.addView(section("AI 데이터 전송"))
        aiSettings.addView(bodyText(
            "AI 자동 답장을 켜고 데이터 전송에 동의한 경우에만 카카오톡 알림의 상대 표시 이름과 메시지 내용이 설정한 HTTPS API 주소로 전송됩니다. API 설정과 암호화된 API 키는 기기의 앱 전용 저장공간에 보관됩니다. 외부 API 사용 요금이 발생할 수 있습니다."
        ))
        aiSettings.addView(actionButton("AI 데이터 전송 동의 철회") {
            StudioPrefs.setAutoReply(this, false)
            StudioPrefs.setDataTransferConsent(this, false)
            refreshStatus()
            Toast.makeText(this, "자동 답장을 끄고 AI 데이터 전송 동의를 철회했습니다.", Toast.LENGTH_LONG).show()
        })
        aiSettings.addView(section("기본 모델"))
        aiSettings.addView(bodyText(
            "Groq: openai/gpt-oss-120b\nNVIDIA: nvidia/nemotron-3-ultra-550b-a55b\n\n" +
                "카카오톡 AI 자동 답장에만 사용됩니다. API 키는 기기 내에서 암호화해 보관합니다."
        ))

        val toggleAiSettings = actionButton("AI 통합 설정 열기") {}
        toggleAiSettings.setOnClickListener {
            val expanded = aiSettings.visibility != View.VISIBLE
            aiSettings.visibility = if (expanded) View.VISIBLE else View.GONE
            toggleAiSettings.text = if (expanded) "AI 통합 설정 닫기" else "AI 통합 설정 열기"
        }
        content.addView(toggleAiSettings)
        content.addView(aiSettings)

        content.addView(section("개인정보"))
        content.addView(bodyText(
            "AI 기능을 사용하지 않는 경우 메시지 내용은 AI 공급자에게 전송되지 않습니다. 알림 접근 권한은 Android 설정에서 직접 관리할 수 있습니다."
        ))
        content.addView(actionButton("개인정보 처리방침 열기") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
            } catch (error: android.content.ActivityNotFoundException) {
                Toast.makeText(this, "웹 브라우저를 열 수 없습니다.", Toast.LENGTH_LONG).show()
            }
        })
        return wrapPage(content)
    }

    private fun showPage(index: Int) {
        if (index !in 0..5 || !::pageHost.isInitialized) return
        val page = pages[index] ?: return
        selectedPage = index
        pageHost.removeAllViews()
        applyPretendard(page)
        pageHost.addView(page, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        if (::bottomNavigation.isInitialized) {
            bottomNavigation.select(index)
            bottomNavigation.visibility = when {
                index == PAGE_EDITOR -> View.GONE
                index == PAGE_INTRODUCTION && !hasCompletedIntroduction() -> View.GONE
                else -> View.VISIBLE
            }
        }
        if (index == 0) refreshStatus()
    }

    private fun hasCompletedIntroduction(): Boolean =
        getSharedPreferences(PREFS_ONBOARDING, MODE_PRIVATE)
            .getBoolean(KEY_INTRODUCTION_COMPLETED, false)

    private fun pageContent() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val sideInset = dp(if (resources.configuration.screenWidthDp >= 600) 28 else 16)
        setPadding(sideInset, dp(14), sideInset, dp(24))
    }

    private fun wrapPage(content: LinearLayout): View =
        ScrollView(this).apply {
            clipToPadding = false
            addView(content)
        }

    private fun section(value: String) = TextView(this).apply {
        text = value
        textSize = 17f
        setTextColor(COLOR_ACCENT)
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(10))
    }

    private fun bodyText(value: String) = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(COLOR_TEXT)
        setPadding(0, dp(5), 0, dp(10))
    }

    private fun infoCard(title: String, description: String) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBackground(COLOR_CARD, 16f)
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 14f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            addView(TextView(this@MainActivity).apply {
                text = description
                textSize = 12f
                setTextColor(COLOR_MUTED)
                setPadding(0, dp(5), 0, 0)
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) }
        }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setSingleLine(true)
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(COLOR_MUTED)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = roundedBackground(COLOR_CARD, 12f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 13f
        minHeight = dp(50)
        isAllCaps = false
        letterSpacing = 0f
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setOnClickListener { action() }
        background = roundedBackground(COLOR_ACCENT, 14f)
        setTextColor(0xFF202712.toInt())
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(7) }
    }

    private fun loadSettings() {
        provider.setText(StudioPrefs.get(this, "provider", "Groq"))
        val selectedProvider = provider.text.toString()
        endpoint.setText(StudioPrefs.get(
            this, "endpoint",
            if (selectedProvider == "NVIDIA") "https://integrate.api.nvidia.com/v1/chat/completions"
            else "https://api.groq.com/openai/v1/chat/completions"
        ))
        model.setText(StudioPrefs.get(
            this, "model",
            if (selectedProvider == "NVIDIA") "nvidia/nemotron-3-ultra-550b-a55b" else "openai/gpt-oss-120b"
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
        if (!benchmarkButton.isEnabled) return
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
            Toast.makeText(this, "AI 자동 답장을 사용하려면 이 선택 기능의 API 키가 필요합니다. 일반 스크립트 실행에는 필요하지 않습니다.", Toast.LENGTH_LONG).show()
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
                    "AI 자동 답장 기능을 사용하지 않는다면 동의하거나 공급자를 설정할 필요가 없습니다. 설정 탭의 'AI 통합 설정'에서 언제든 동의를 철회할 수 있습니다."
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
        val bot = if (StudioPrefs.automationEnabled(this)) {
            "켜짐 · " + (StudioPrefs.activeScriptId(this) ?: "스크립트 미지정")
        } else {
            "꺼짐"
        }
        status.text = "카카오톡 알림 접근: $permission\nSTUDIO 이벤트 API: $bot\nAI 자동 답장: $auto\nAI 데이터 전송 동의: $consent"
        if (::automationToggleButton.isInitialized) {
            automationToggleButton.text = if (StudioPrefs.automationEnabled(this)) {
                "스크립트 자동화 끄기"
            } else {
                "스크립트 자동화 켜기"
            }
        }
    }

    private fun showError(title: String, error: Exception) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(error.message ?: error.javaClass.simpleName)
            .setPositiveButton("확인", null)
            .show()
    }

    private fun roundedBackground(color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp.toInt()).toFloat()
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroy() {
        directAiChatPanel?.shutdown()
        if (::scriptExecutionManager.isInitialized) scriptExecutionManager.shutdown()
        benchmarkExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val STATE_SELECTED_PAGE = "selected_bottom_page"
        private const val PREFS_ONBOARDING = "studio_onboarding"
        private const val KEY_INTRODUCTION_COMPLETED = "introduction_completed"
        private const val PAGE_WORKSPACE = 0
        private const val PAGE_EDITOR = 2
        private const val PAGE_INTRODUCTION = 5
        private const val MAX_HIGHLIGHT_CHARACTERS = 20_000
        private const val MAX_CONSOLE_ENTRIES = 500
        private const val PRIVACY_POLICY_URL = "https://aaai-code539.github.io/studio-auto-reply/privacy-policy.html"
        private const val COLOR_ACCENT = 0xFFBCCF5F.toInt()
        private const val COLOR_BACKGROUND = 0xFF0B1220.toInt()
        private const val COLOR_SURFACE = 0xFF101827.toInt()
        private const val COLOR_CARD = 0xFF1A2638.toInt()
        private const val COLOR_TEXT = 0xFFE6EDF7.toInt()
        private const val COLOR_MUTED = 0xFF9AA7B8.toInt()
    }
}