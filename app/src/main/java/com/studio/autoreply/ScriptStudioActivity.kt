package com.studio.autoreply

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Phone-first source editor with a clear file / code / output / action hierarchy. */
class ScriptStudioActivity : Activity() {
    private lateinit var repository: ScriptRepository
    private lateinit var editor: EditText
    private lateinit var nameView: TextView
    private lateinit var languageView: TextView
    private lateinit var output: TextView
    private lateinit var runButton: TextView
    private var current: ScriptDocument? = null
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StudioUi.initialize(this)
        repository = ScriptRepository(this)
        window.statusBarColor = StudioUi.background
        window.navigationBarColor = StudioUi.surface
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        buildUi()
        openFromIntent()
        if (intent.getBooleanExtra("show_files", false)) showFiles()
        if (intent.getBooleanExtra("create_new", false)) createScript()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 14), StudioUi.dp(this@ScriptStudioActivity, 10),
                StudioUi.dp(this@ScriptStudioActivity, 14), StudioUi.dp(this@ScriptStudioActivity, 10))
            setBackgroundColor(StudioUi.background)
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    val ime = insets.getInsets(WindowInsets.Type.ime())
                    view.setPadding(
                        StudioUi.dp(this@ScriptStudioActivity, 14),
                        bars.top + StudioUi.dp(this@ScriptStudioActivity, 5),
                        StudioUi.dp(this@ScriptStudioActivity, 14),
                        maxOf(bars.bottom, ime.bottom) + StudioUi.dp(this@ScriptStudioActivity, 6)
                    )
                    insets
                }
            } else {
                setPadding(StudioUi.dp(this@ScriptStudioActivity, 14), StudioUi.dp(this@ScriptStudioActivity, 8),
                    StudioUi.dp(this@ScriptStudioActivity, 14), StudioUi.dp(this@ScriptStudioActivity, 8))
            }
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(StudioUi.action(this, "‹ 뒤로") { finish() })
        val title = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 8), 0, StudioUi.dp(this@ScriptStudioActivity, 8), 0)
        }
        title.addView(StudioUi.label(this, "코드 편집기", 16f, StudioUi.text, true))
        title.addView(StudioUi.label(this, "로컬 소스 · UTF-8", 9f, StudioUi.muted, true))
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(StudioUi.action(this, "파일 열기") { showFiles() })
        root.addView(top)

        StudioUi.addGap(this, root, 7)
        val fileCard = StudioUi.panel(this, 10)
        val fileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val fileLabels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        nameView = StudioUi.label(this, "새 스크립트", 16f, StudioUi.text, true)
        languageView = StudioUi.label(this, "언어를 선택하세요", 11f, StudioUi.muted)
        fileLabels.addView(nameView)
        StudioUi.addGap(this, fileLabels, 5)
        fileLabels.addView(languageView)
        fileRow.addView(fileLabels, LinearLayout.LayoutParams(0, -2, 1f))
        fileRow.addView(StudioUi.chip(this, "LOCAL", StudioUi.accent))
        fileCard.addView(fileRow)
        root.addView(fileCard)

        StudioUi.addGap(this, root, 7)
        val editorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        editorHeader.addView(StudioUi.label(this, "소스 코드", 14f, StudioUi.text, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        editorHeader.addView(StudioUi.label(this, "UTF-8", 10f, StudioUi.muted))
        root.addView(editorHeader)
        StudioUi.addGap(this, root, 5)

        editor = EditText(this).apply {
            gravity = Gravity.TOP or Gravity.START
            typeface = StudioUi.mono()
            textSize = 14f
            setTextColor(StudioUi.text)
            setHintTextColor(StudioUi.muted)
            hint = "// 코드를 입력하세요"
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 12), StudioUi.dp(this@ScriptStudioActivity, 12),
                StudioUi.dp(this@ScriptStudioActivity, 12), StudioUi.dp(this@ScriptStudioActivity, 12))
            background = StudioUi.shape(this@ScriptStudioActivity, StudioUi.surface, 12, StudioUi.border)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(true)
            isVerticalScrollBarEnabled = true
        }
        root.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        StudioUi.addGap(this, root, 8)
        val consoleHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        consoleHeader.addView(StudioUi.label(this, "실행 결과", 13f, StudioUi.text, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        consoleHeader.addView(StudioUi.chip(this, "OUTPUT", StudioUi.green))
        root.addView(consoleHeader)
        StudioUi.addGap(this, root, 7)

        val console = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 13), StudioUi.dp(this@ScriptStudioActivity, 11),
                StudioUi.dp(this@ScriptStudioActivity, 13), StudioUi.dp(this@ScriptStudioActivity, 11))
            background = StudioUi.shape(this@ScriptStudioActivity, StudioUi.surfaceRaised, 10, StudioUi.border)
        }
        output = StudioUi.label(this, "실행 대기 중", 11f, StudioUi.consoleMuted)
        output.typeface = StudioUi.mono()
        output.maxLines = 4
        console.addView(output)
        root.addView(console, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            StudioUi.dp(this, 76)))

        StudioUi.addGap(this, root, 7)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(StudioUi.action(this, "저장") { saveCurrent() },
            LinearLayout.LayoutParams(0, -2, 1f))
        StudioUi.addRowGap(this, actions, 9)
        runButton = StudioUi.action(this, "▶ 실행", true) { runCurrent() }
        actions.addView(runButton, LinearLayout.LayoutParams(0, -2, 1f))
        actions.minimumHeight = StudioUi.dp(this, 48)
        root.addView(actions)
        StudioUi.addGap(this, root, 5)
        root.addView(StudioUi.action(this, "이 JavaScript를 MessengerBot으로 지정") { activateBotScript() },
            LinearLayout.LayoutParams(-1, StudioUi.dp(this, 42)))
        setContentView(root)
    }

    private fun openFromIntent() {
        val id = intent.getStringExtra("script_id") ?: return
        val languageName = intent.getStringExtra("script_language") ?: return
        val language = try { ScriptLanguage.valueOf(languageName) } catch (_: Exception) { return }
        val name = intent.getStringExtra("script_name") ?: id
        try {
            current = repository.read(id, language, name)
            showCurrent()
        } catch (error: Exception) {
            toast(error.message ?: "스크립트를 열지 못했습니다.")
        }
    }

    private fun createScript() {
        val nameInput = EditText(this).apply {
            hint = "예: notification-helper"
            setSingleLine(true)
            textSize = 16f
            setTextColor(StudioUi.text)
        }
        val languages = ScriptLanguage.values()
        var selected = languages.indexOf(ScriptLanguage.JAVASCRIPT).coerceAtLeast(0)
        val languageChoices = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        languages.forEachIndexed { index, language ->
            val status = if (language == ScriptLanguage.JAVASCRIPT || language == ScriptLanguage.PYTHON) "실행 가능" else "편집 전용"
            val option = RadioButton(this).apply {
                text = "${language.displayName}  ·  $status"
                textSize = 14f
                setTextColor(StudioUi.text)
                isChecked = index == selected
                setOnClickListener { selected = index }
            }
            languageChoices.addView(option)
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 20), StudioUi.dp(this@ScriptStudioActivity, 8),
                StudioUi.dp(this@ScriptStudioActivity, 20), 0)
            addView(StudioUi.label(this@ScriptStudioActivity, "스크립트 이름", 12f, StudioUi.muted, true))
            StudioUi.addGap(this@ScriptStudioActivity, this, 5)
            addView(nameInput)
            StudioUi.addGap(this@ScriptStudioActivity, this, 14)
            addView(StudioUi.label(this@ScriptStudioActivity, "프로그래밍 언어", 12f, StudioUi.muted, true))
            StudioUi.addGap(this@ScriptStudioActivity, this, 5)
            addView(languageChoices)
        }
        AlertDialog.Builder(this)
            .setTitle("새 스크립트")
            .setView(box)
            .setNegativeButton("취소", null)
            .setPositiveButton("만들기") { _, _ ->
                val language = languages[selected]
                val name = nameInput.text.toString().trim().ifBlank { "untitled" }
                val initial = when (language) {
                    ScriptLanguage.JAVASCRIPT -> "// $name\nBot.log('Hello, STUDIO');\n"
                    ScriptLanguage.PYTHON -> "# $name\nprint('Hello, STUDIO')\nBot.log('Python ready')\n"
                    else -> "// $name\n// 현재 이 언어는 파일 편집만 지원합니다.\n"
                }
                try {
                    current = repository.create(name, language, initial)
                    showCurrent()
                } catch (error: Exception) {
                    toast(error.message ?: "스크립트를 만들지 못했습니다.")
                }
            }
            .show()
    }

    private fun showFiles() {
        val documents = repository.list()
        if (documents.isEmpty()) {
            toast("저장된 스크립트가 없습니다. 새 스크립트를 만들어 보세요.")
            return
        }
        val scroll = ScrollView(this)
        val rows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StudioUi.dp(this@ScriptStudioActivity, 16), StudioUi.dp(this@ScriptStudioActivity, 8),
                StudioUi.dp(this@ScriptStudioActivity, 16), StudioUi.dp(this@ScriptStudioActivity, 8))
        }
        scroll.addView(rows)
        val dialog = AlertDialog.Builder(this)
            .setTitle("스크립트 파일")
            .setView(scroll)
            .setNegativeButton("닫기", null)
            .create()
        documents.forEach { document ->
            val row = StudioUi.action(this,
                "${document.name}\n${document.language.displayName}  ·  .${document.language.fileExtension}") {
                try {
                    current = repository.read(document.id, document.language, document.name)
                    showCurrent()
                    dialog.dismiss()
                } catch (error: Exception) {
                    toast(error.message ?: "파일을 열지 못했습니다.")
                }
            }
            row.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            rows.addView(row, StudioUi.margin(this, bottom = 8))
        }
        dialog.show()
    }

    private fun showCurrent() {
        val document = current ?: return
        nameView.text = document.name
        languageView.text = "${document.language.displayName}  ·  .${document.language.fileExtension}"
        editor.setText(document.content)
        val executable = document.language == ScriptLanguage.JAVASCRIPT || document.language == ScriptLanguage.PYTHON
        runButton.isEnabled = executable
        runButton.alpha = if (executable) 1f else 0.45f
        output.text = if (executable) "실행 대기 중" else "이 언어는 현재 편집 및 저장만 지원합니다."
        output.setTextColor(StudioUi.consoleMuted)
    }

    private fun saveCurrent(): Boolean {
        val document = current
        if (document == null) {
            toast("먼저 스크립트를 만들거나 파일을 여세요.")
            return false
        }
        return try {
            current = repository.save(document.copy(content = editor.text.toString()))
            output.text = "저장 완료 · ${document.name}"
            output.setTextColor(StudioUi.green)
            true
        } catch (error: Exception) {
            output.text = "저장 실패 · ${error.message}"
            output.setTextColor(StudioUi.red)
            false
        }
    }

    private fun activateBotScript() {
        val document = current
        if (document == null) {
            toast("먼저 JavaScript 스크립트를 열어.")
            return
        }
        if (document.language != ScriptLanguage.JAVASCRIPT) {
            toast("MessengerBot API1/API2 호환은 JavaScript만 지원해.")
            return
        }
        if (!saveCurrent()) return
        val saved = current ?: return
        StudioPrefs.setActiveBotScriptId(this, saved.id)
        StudioPrefs.setBotScriptEnabled(this, true)
        output.text = "MessengerBot 활성화 · ${saved.name}\\nAPI1 response() / API2 message listener"
        output.setTextColor(StudioUi.green)
        toast("이 스크립트를 MessengerBot으로 지정했어. 알림 접근 권한이 필요해.")
    }

    private fun runCurrent() {
        val document = current
        if (document == null) {
            toast("먼저 스크립트를 만들거나 파일을 여세요.")
            return
        }
        if (document.language != ScriptLanguage.JAVASCRIPT && document.language != ScriptLanguage.PYTHON) {
            output.text = "이 언어의 실행 엔진은 아직 연결되지 않았습니다."
            return
        }
        if (!saveCurrent()) return
        val saved = current ?: return
        runButton.isEnabled = false
        runButton.text = "실행 중…"
        output.text = "스크립트를 실행하고 있습니다."
        output.setTextColor(StudioUi.amber)
        executor.execute {
            val api = LocalStudioBotApi(applicationContext)
            val request = ScriptExecutionRequest(saved.id, saved.content, 10_000L)
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            val result = try {
                if (saved.language == ScriptLanguage.JAVASCRIPT) {
                    RhinoJavaScriptRuntime().execute(request, api, cancelled)
                } else {
                    PythonScriptRuntime(applicationContext).execute(request, api, cancelled)
                }
            } catch (error: Throwable) {
                ScriptExecutionResult(false, error = error.message ?: error.javaClass.simpleName)
            }
            runOnUiThread {
                runButton.isEnabled = true
                runButton.text = "▶ 실행"
                output.text = if (result.success) {
                    "완료 · ${result.durationMillis}ms\n${result.output}"
                } else {
                    "오류 · ${result.durationMillis}ms\n${result.error}"
                }
                output.setTextColor(if (result.success) StudioUi.green else StudioUi.red)
                StudioConsole.info(if (result.success) "Script completed in ${result.durationMillis}ms" else "Script failed: ${result.error ?: "unknown error"}")
            }
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
