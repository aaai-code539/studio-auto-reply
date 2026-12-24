package com.studio.autoreply

import android.content.Context
import java.io.File
import java.util.Properties
import java.util.UUID

data class ScriptDocument(
    val id: String,
    val name: String,
    val language: ScriptLanguage,
    val content: String,
    val updatedAt: Long
)

/** Stores scripts and display metadata inside app-private storage. */
class ScriptRepository(context: Context) {
    private val root = File(context.filesDir, "studio/scripts").apply {
        if (!exists() && !mkdirs()) {
            throw IllegalStateException("스크립트 저장공간을 만들 수 없습니다.")
        }
    }.canonicalFile
    private val metadataRoot = File(root, ".metadata").apply {
        if (!exists() && !mkdirs()) {
            throw IllegalStateException("스크립트 메타데이터 저장공간을 만들 수 없습니다.")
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
        file.writeText(initialContent, Charsets.UTF_8)
        writeName(id, safeName)
        return ScriptDocument(id, safeName, language, initialContent, file.lastModified())
    }

    @Synchronized
    fun save(document: ScriptDocument): ScriptDocument {
        val safeName = validateName(document.name)
        val file = scriptFile(document.id, document.language)
        file.writeText(document.content, Charsets.UTF_8)
        writeName(document.id, safeName)
        return document.copy(name = safeName, updatedAt = file.lastModified())
    }

    @Synchronized
    fun read(id: String, language: ScriptLanguage, name: String): ScriptDocument {
        val file = scriptFile(id, language)
        require(file.isFile) { "스크립트 파일을 찾을 수 없습니다." }
        val displayName = readName(id) ?: validateName(name)
        return ScriptDocument(
            id, displayName, language, file.readText(Charsets.UTF_8), file.lastModified()
        )
    }

    @Synchronized
    fun list(): List<ScriptDocument> =
        root.listFiles()
            ?.filter { it.isFile && it.extension.isNotBlank() }
            ?.mapNotNull { file ->
                val language = ScriptLanguage.fromExtension(file.extension) ?: return@mapNotNull null
                val id = file.nameWithoutExtension
                val displayName = readName(id) ?: id
                ScriptDocument(id, displayName, language, "", file.lastModified())
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()

    @Synchronized
    fun delete(id: String, language: ScriptLanguage) {
        val file = scriptFile(id, language)
        if (file.exists() && !file.delete()) {
            throw IllegalStateException("스크립트를 삭제하지 못했습니다.")
        }
        metadataFile(id).delete()
    }

    private fun writeName(id: String, name: String) {
        val properties = Properties().apply { setProperty("name", name) }
        metadataFile(id).outputStream().use { properties.store(it, "STUDIO script metadata") }
    }

    private fun readName(id: String): String? {
        val file = metadataFile(id)
        if (!file.isFile) return null
        return try {
            val properties = Properties()
            file.inputStream().use { properties.load(it) }
            properties.getProperty("name")?.let { validateName(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun metadataFile(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}"))) { "잘못된 스크립트 ID입니다." }
        val file = File(metadataRoot, "$id.properties").canonicalFile
        require(file.parentFile == metadataRoot) { "허용되지 않은 메타데이터 경로입니다." }
        return file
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
}
