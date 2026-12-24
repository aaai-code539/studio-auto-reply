package com.studio.autoreply

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** First usable script workspace: create, edit, save and run JavaScript files. */
class ScriptStudioActivity : Activity() {
    private lateinit var repository: ScriptRepository
    private lateinit var list: LinearLayout
    private lateinit var editor: EditText
    private lateinit var nameView: TextView
    private lateinit var languageView: TextView
    private lateinit var output: TextView
    private var current: ScriptDocument? = null
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = ScriptRepository(this)
        buildUi()
        refreshList()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 18, 18, 18)
        }
        root.addView(TextView(this).apply {
            text = "STUDIO Script Studio"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "코드 작성 · 저장 · 실행 (JavaScript / Python)"
            textSize = 13f
        })
        root.addView(button("새 스크립트") { createScript() })
        nameView = TextView(this).apply { text = "선택된 스크립트 없음"; textSize = 16f }
        root.addView(nameView)
        languageView = TextView(this).apply { text = "언어: -"; textSize = 13f }
        root.addView(languageView)

        editor = EditText(this).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 14f
            minLines = 12
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText("// STUDIO JavaScript\nBot.log('Hello, STUDIO');\n")
        }
        root.addView(editor, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(button("저장") { saveCurrent() })
        root.addView(button("코드 실행") { runCurrent() })
        output = TextView(this).apply {
            text = "실행 결과가 여기에 표시됩니다."
            textSize = 13f
            setPadding(0, 12, 0, 12)
        }
        root.addView(output)
        root.addView(TextView(this).apply {
            text = "지원 파일 형식: " + ScriptLanguage.values().joinToString { it.fileExtension }
            textSize = 11f
        })

        val scroll = ScrollView(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(TextView(this).apply { text = "내 스크립트"; textSize = 18f })
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
    }

    private fun createScript() {
        val nameInput = EditText(this).apply { hint = "스크립트 이름" }
        val languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ScriptStudioActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ScriptLanguage.values().map { it.displayName }
            )
            setSelection(ScriptLanguage.values().indexOf(ScriptLanguage.JAVASCRIPT))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 8)
            addView(nameInput)
            addView(languageSpinner)
        }
        AlertDialog.Builder(this)
            .setTitle("스크립트 만들기")
            .setView(box)
            .setNegativeButton("취소", null)
            .setPositiveButton("만들기") { _, _ ->
                val language = ScriptLanguage.values()[languageSpinner.selectedItemPosition]
                val name = nameInput.text.toString().trim().ifBlank { "untitled" }
                val initial = when (language) {
                    ScriptLanguage.JAVASCRIPT -> "// $name\nBot.log('Hello, STUDIO');\n"
                    ScriptLanguage.PYTHON -> "# $name\nprint('Hello, STUDIO')\nBot.log('Python ready')\n"
                    else -> "// $name\n# 이 언어의 실행 엔진은 아직 연결되지 않았습니다.\n"
                }
                try {
                    current = repository.create(name, language, initial)
                    showCurrent()
                    refreshList()
                } catch (error: Exception) {
                    toast(error.message ?: "스크립트를 만들지 못했습니다.")
                }
            }
            .show()
    }

    private fun refreshList() {
        list.removeViews(1, (list.childCount - 1).coerceAtLeast(0))
        repository.list().forEach { item ->
            list.addView(button("${item.name}  ·  ${item.language.displayName}") {
                try {
                    current = repository.read(item.id, item.language, item.name)
                    showCurrent()
                } catch (error: Exception) {
                    toast(error.message ?: "스크립트를 열지 못했습니다.")
                }
            })
        }
    }

    private fun showCurrent() {
        val document = current ?: return
        nameView.text = document.name
        languageView.text = "언어: ${document.language.displayName} (. ${document.language.fileExtension})"
        editor.setText(document.content)
        output.text = "저장된 스크립트: ${document.name}"
    }

    private fun saveCurrent() {
        val document = current
        if (document == null) {
            toast("먼저 스크립트를 만드세요.")
            return
        }
        try {
            current = repository.save(document.copy(content = editor.text.toString()))
            output.text = "저장 완료: ${document.name}"
            refreshList()
        } catch (error: Exception) {
            output.text = "저장 실패: ${error.message}"
        }
    }

    private fun runCurrent() {
        val document = current
        if (document == null) {
            toast("먼저 스크립트를 만드세요.")
            return
        }
        if (document.language != ScriptLanguage.JAVASCRIPT && document.language != ScriptLanguage.PYTHON) {
            output.text = "${document.language.displayName} 실행 엔진은 아직 연결되지 않았습니다."
            return
        }
        saveCurrent()
        val saved = current ?: return
        output.text = "실행 중..."
        executor.execute {
            val api = LocalStudioBotApi(this)
            val request = ScriptExecutionRequest(saved.id, saved.content, 10_000L)
            val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
            val result = if (saved.language == ScriptLanguage.JAVASCRIPT) {
                RhinoJavaScriptRuntime().execute(request, api, cancelled)
            } else {
                PythonScriptRuntime(this).execute(request, api, cancelled)
            }
            runOnUiThread {
                output.text = if (result.success) {
                    "실행 완료 (${result.durationMillis}ms)\n${result.output}"
                } else {
                    "실행 오류 (${result.durationMillis}ms)\n${result.error}"
                }
            }
        }
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        minHeight = 46
        setOnClickListener { action() }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
