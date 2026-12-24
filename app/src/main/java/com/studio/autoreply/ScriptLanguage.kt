package com.studio.autoreply

/** File types recognized by the STUDIO script workspace. */
enum class ScriptLanguage(
    val displayName: String,
    val fileExtension: String,
    val runtimeKind: RuntimeKind
) {
    JAVASCRIPT("JavaScript", "js", RuntimeKind.EMBEDDED),
    TYPESCRIPT("TypeScript", "ts", RuntimeKind.COMPILED),
    PYTHON("Python", "py", RuntimeKind.EMBEDDED),
    KOTLIN("Kotlin", "kt", RuntimeKind.JVM),
    JAVA("Java", "java", RuntimeKind.JVM),
    LUA("Lua", "lua", RuntimeKind.EMBEDDED),
    C("C", "c", RuntimeKind.NATIVE),
    CPP("C++", "cpp", RuntimeKind.NATIVE),
    CSHARP("C#", "cs", RuntimeKind.COMPILED),
    GO("Go", "go", RuntimeKind.COMPILED),
    RUST("Rust", "rs", RuntimeKind.NATIVE),
    PHP("PHP", "php", RuntimeKind.EMBEDDED),
    SWIFT("Swift", "swift", RuntimeKind.COMPILED),
    DART("Dart", "dart", RuntimeKind.COMPILED),
    SQL("SQL", "sql", RuntimeKind.DATA),
    HTML("HTML", "html", RuntimeKind.MARKUP),
    CSS("CSS", "css", RuntimeKind.MARKUP);

    companion object {
        fun fromExtension(extension: String): ScriptLanguage? =
            values().firstOrNull { it.fileExtension.equals(extension, ignoreCase = true) }
    }
}

enum class RuntimeKind { EMBEDDED, COMPILED, JVM, NATIVE, DATA, MARKUP }
