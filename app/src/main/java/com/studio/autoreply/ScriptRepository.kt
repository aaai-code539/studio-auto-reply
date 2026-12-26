package com.studio.autoreply

import android.content.Context
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class ScriptDocument(
    val id: String,
    val name: String,
    val language: ScriptLanguage,
    val content: String,
    val updatedAt: Long
)

/** Stores scripts inside the app-private directory; user input is never a path. */
class ScriptRepository(context: Context) {
    private val root = File(context.filesDir, "studio/scripts").apply {
        if (!exists() && !mkdirs()) {
            throw IllegalStateException("스크립트 저장공간을 만들 수 없습니다.")
        }
    }.canonicalFile

    @Synchronized
    fun create(
        name: String,
        language: ScriptLanguage,
        initialContent: String = ""
    ): ScriptDocument {
        val safeName = validateName(name)
        val id = UUID.randomUUID().toString()
        val file = scriptFile(id, language)
        synchronized(storageLock) {
            file.writeText(initialContent, Charsets.UTF_8)
            revisionCounter.incrementAndGet()
        }
        return ScriptDocument(id, safeName, language, initialContent, file.lastModified())
    }

    @Synchronized
    fun save(document: ScriptDocument): ScriptDocument {
        val safeName = validateName(document.name)
        val file = scriptFile(document.id, document.language)
        synchronized(storageLock) {
            file.writeText(document.content, Charsets.UTF_8)
            revisionCounter.incrementAndGet()
        }
        return document.copy(name = safeName, updatedAt = file.lastModified())
    }

    @Synchronized
    fun read(id: String, language: ScriptLanguage, name: String): ScriptDocument {
        val file = scriptFile(id, language)
        require(file.isFile) { "스크립트 파일을 찾을 수 없습니다." }
        return ScriptDocument(
            id, validateName(name), language, file.readText(Charsets.UTF_8), file.lastModified()
        )
    }

    /**
     * Checks the revision and reads changed JavaScript under the same lock as writes.
     * A null document means the caller's cached snapshot is still current.
     */
    fun readJavaScriptSnapshotIfChanged(
        id: String,
        knownRevision: Long
    ): Pair<ScriptDocument?, Long> = synchronized(storageLock) {
        val currentRevision = revisionCounter.get()
        if (currentRevision == knownRevision) {
            return@synchronized Pair(null, currentRevision)
        }

        val file = scriptFile(id, ScriptLanguage.JAVASCRIPT)
        require(file.isFile) { "활성 봇 스크립트를 찾을 수 없습니다." }
        val document = ScriptDocument(
            id = id,
            name = id,
            language = ScriptLanguage.JAVASCRIPT,
            content = file.readText(Charsets.UTF_8),
            updatedAt = file.lastModified()
        )
        Pair(document, revisionCounter.get())
    }

    @Synchronized
    fun list(): List<ScriptDocument> =
        root.listFiles()
            ?.filter { it.isFile && it.extension.isNotBlank() }
            ?.mapNotNull { file ->
                val language = ScriptLanguage.fromExtension(file.extension) ?: return@mapNotNull null
                ScriptDocument(
                    file.nameWithoutExtension,
                    file.nameWithoutExtension,
                    language,
                    "",
                    file.lastModified()
                )
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()

    @Synchronized
    fun delete(id: String, language: ScriptLanguage) {
        val file = scriptFile(id, language)
        synchronized(storageLock) {
            if (file.exists() && !file.delete()) {
                throw IllegalStateException("스크립트를 삭제하지 못했습니다.")
            }
            revisionCounter.incrementAndGet()
        }
    }

    private fun scriptFile(id: String, language: ScriptLanguage): File {
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}"))) { "잘못된 스크립트 ID입니다." }
        val file = File(root, "$id.${language.fileExtension}").canonicalFile
        require(file.parentFile == root) { "허용되지 않은 파일 경로입니다." }
        return file
    }

    private fun validateName(name: String): String {
        val value = name.trim()
        require(value.isNotEmpty() && value.length <= 80) {
            "스크립트 이름은 1~80자로 입력하세요."
        }
        require(value.none { it == '/' || it == '\\' || it.isISOControl() }) {
            "스크립트 이름에 경로 문자나 제어 문자를 사용할 수 없습니다."
        }
        return value
    }

    companion object {
        private val storageLock = Any()
        private val revisionCounter = AtomicLong(0L)

    }
}
