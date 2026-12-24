package dev.localmind.tools.project

import dev.localmind.data.files.FileEntry
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.GitIgnore
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject

/**
 * Bounded project index.
 *
 * The rule from the blueprint: never send the whole repository to a 2B model.
 * This walks the workspace once, with ignore rules and hard caps, and answers
 * the three questions the agent actually needs: what kind of project is this,
 * which files exist, and where is a symbol defined.
 */
class ProjectIndexer(private val files: FileStore) {

    /**
     * WS-003: the project's own `.gitignore`, loaded once per index run.
     *
     * Only the root file is read. Nested `.gitignore` files are not consulted,
     * and this class does not claim to: a partial implementation that silently
     * ignored a nested file would be worse than one that says what it does.
     */
    private var projectIgnore: GitIgnore = GitIgnore.EMPTY

    data class IndexedFile(
        val path: String,
        val sizeBytes: Long,
        val language: String?,
    )

    data class ProjectInfo(
        val kinds: List<String>,
        val buildFiles: List<String>,
        val languages: Map<String, Int>,
        val fileCount: Int,
        val totalBytes: Long,
        val entryPoints: List<String>,
        val truncated: Boolean,
        val scannedFiles: Int,
    )

    data class SymbolHit(val path: String, val line: Int, val kind: String, val name: String) {
        val display: String get() = "$path:$line  $kind $name"
    }

    private val ignoredDirectories = setOf(
        ".git", "build", ".gradle", ".idea", "node_modules", "dist", "out", "target",
        "vendor", "__pycache__", ".cxx", "Pods", ".venv", "venv", "coverage", ".next",
    )

    private val ignoredFiles = setOf(
        ".DS_Store", "local.properties", "thumbs.db",
    )

    /** Files we never read or show: credentials and key material. */
    private val secretPatterns = listOf(
        ".env", "id_rsa", "id_ed25519", "keystore", ".jks", ".p12", "credentials",
        "secrets", ".npmrc", ".netrc", "google-services.json",
    )

    private val languageByExtension = mapOf(
        "kt" to "Kotlin", "kts" to "Kotlin", "java" to "Java", "py" to "Python",
        "js" to "JavaScript", "jsx" to "JavaScript", "ts" to "TypeScript", "tsx" to "TypeScript",
        "rs" to "Rust", "go" to "Go", "c" to "C", "h" to "C", "cpp" to "C++", "hpp" to "C++",
        "cs" to "C#", "rb" to "Ruby", "php" to "PHP", "swift" to "Swift", "dart" to "Dart",
        "md" to "Markdown", "json" to "JSON", "yaml" to "YAML", "yml" to "YAML",
        "xml" to "XML", "gradle" to "Gradle", "toml" to "TOML", "sh" to "Shell",
    )

    private val buildFileNames = setOf(
        "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
        "pom.xml", "package.json", "Cargo.toml", "go.mod", "requirements.txt",
        "pyproject.toml", "Makefile", "CMakeLists.txt", "pubspec.yaml",
    )

    fun isIgnored(path: String): Boolean {
        val segments = path.split('/')
        if (segments.any { it in ignoredDirectories }) return true
        val name = segments.last()
        if (name in ignoredFiles) return true
        if (name.endsWith(".min.js") || name.endsWith(".map")) return true
        // The project's own rules, after the built-in ones.
        if (projectIgnore.matches(path, isDirectory = false)) return true
        if (projectIgnore.matches(path, isDirectory = true)) return true
        return isSecret(path)
    }

    fun isSecret(path: String): Boolean {
        val lower = path.lowercase()
        val name = lower.substringAfterLast('/')
        return secretPatterns.any { name.contains(it) }
    }

    fun languageOf(path: String): String? =
        languageByExtension[path.substringAfterLast('.', "").lowercase()]

    /** Walks the workspace with caps. Returns what it saw and whether it stopped early. */
    /**
     * Reads the root `.gitignore`, if there is one. A failure here is not fatal:
     * the built-in rules still apply and the scan continues.
     */
    private suspend fun loadProjectIgnore() {
        projectIgnore = runCatching {
            GitIgnore.parse(files.read(".gitignore", maxBytes = 64_000).bytes.toString(Charsets.UTF_8))
        }.getOrDefault(GitIgnore.EMPTY)
    }

    suspend fun walk(maxFiles: Int = 800, maxDepth: Int = 8): Pair<List<IndexedFile>, Boolean> {
        loadProjectIgnore()
        val out = mutableListOf<IndexedFile>()
        var truncated = false

        suspend fun visit(path: String, depth: Int) {
            if (depth > maxDepth || out.size >= maxFiles) {
                truncated = true
                return
            }
            val entries: List<FileEntry> = runCatching { files.list(path) }.getOrDefault(emptyList())
            for (entry in entries) {
                if (out.size >= maxFiles) {
                    truncated = true
                    return
                }
                if (isIgnored(entry.path)) continue
                if (entry.isDirectory) {
                    visit(entry.path, depth + 1)
                } else {
                    out += IndexedFile(entry.path, entry.sizeBytes, languageOf(entry.path))
                }
            }
        }

        visit("", 0)
        return out to truncated
    }

    suspend fun info(): ProjectInfo {
        val (indexed, truncated) = walk()
        val byLanguage = indexed.mapNotNull { it.language }
            .groupingBy { it }
            .eachCount()
            .toList()
            .sortedByDescending { it.second }
            .toMap()

        val kinds = mutableListOf<String>()
        if (indexed.any { it.path.endsWith(".kt") || it.path.endsWith(".kts") }) {
            if (indexed.any { it.path.endsWith("AndroidManifest.xml") }) kinds += "Android"
            kinds += "Kotlin"
        }
        if (indexed.any { it.path.endsWith(".java") }) kinds += "Java"
        if (indexed.any { it.path.endsWith(".py") }) kinds += "Python"
        if (indexed.any { it.path.endsWith(".ts") || it.path.endsWith(".tsx") }) kinds += "TypeScript"
        if (indexed.any { it.path.endsWith(".rs") }) kinds += "Rust"
        if (indexed.any { it.path.endsWith(".go") }) kinds += "Go"

        return ProjectInfo(
            kinds = kinds.distinct(),
            buildFiles = indexed.map { it.path }.filter { it.substringAfterLast('/') in buildFileNames },
            languages = byLanguage,
            fileCount = indexed.size,
            totalBytes = indexed.sumOf { it.sizeBytes },
            entryPoints = indexed.map { it.path }.filter { path ->
                path.endsWith("MainActivity.kt") || path.endsWith("main.py") ||
                    path.endsWith("index.js") || path.endsWith("main.rs") || path.endsWith("main.go")
            },
            truncated = truncated,
            scannedFiles = indexed.size,
        )
    }

    /**
     * Symbol search. Regex-based, per language: a real parser for every language
     * would be more code than this app, and for locating a definition it is
     * accurate enough — the model then reads the file to confirm.
     */
    suspend fun symbols(query: String, maxFiles: Int = 120, maxHits: Int = 40): List<SymbolHit> {
        val (indexed, _) = walk(maxFiles = maxFiles)
        val pattern = query.lowercase()
        val hits = mutableListOf<SymbolHit>()

        for (file in indexed) {
            if (hits.size >= maxHits) break
            val language = file.language ?: continue
            if (isSecret(file.path)) continue
            if (file.sizeBytes > 400_000) continue

            val text = runCatching { String(files.read(file.path, 400_000).bytes, Charsets.UTF_8) }
                .getOrNull() ?: continue

            text.lineSequence().forEachIndexed { index, line ->
                if (hits.size >= maxHits) return@forEachIndexed
                val match = matchSymbol(language, line) ?: return@forEachIndexed
                if (match.second.lowercase().contains(pattern) || pattern.isEmpty()) {
                    hits += SymbolHit(file.path, index + 1, match.first, match.second)
                }
            }
        }
        return hits
    }

    private fun matchSymbol(language: String, line: String): Pair<String, String>? {
        val trimmed = line.trim()
        val patterns: List<Pair<String, Regex>> = when (language) {
            "Kotlin" -> listOf(
                "fun" to Regex("""^(?:[\w@]+\s+)*fun\s+(?:<[^>]+>\s*)?([A-Za-z_][\w]*)"""),
                "class" to Regex("""^(?:[\w@]+\s+)*(?:data\s+|sealed\s+|abstract\s+|open\s+|enum\s+)?class\s+([A-Za-z_][\w]*)"""),
                "object" to Regex("""^(?:[\w@]+\s+)*object\s+([A-Za-z_][\w]*)"""),
                "interface" to Regex("""^(?:[\w@]+\s+)*interface\s+([A-Za-z_][\w]*)"""),
            )
            "Java" -> listOf(
                "method" to Regex("""^(?:public|private|protected|static|final|\s)*[\w<>\[\]]+\s+([A-Za-z_][\w]*)\s*\("""),
                "class" to Regex("""^(?:public|private|protected|abstract|final|\s)*class\s+([A-Za-z_][\w]*)"""),
            )
            "Python" -> listOf(
                "def" to Regex("""^\s*(?:async\s+)?def\s+([A-Za-z_][\w]*)"""),
                "class" to Regex("""^\s*class\s+([A-Za-z_][\w]*)"""),
            )
            "TypeScript", "JavaScript" -> listOf(
                "function" to Regex("""^(?:export\s+)?(?:async\s+)?function\s+([A-Za-z_$][\w$]*)"""),
                "class" to Regex("""^(?:export\s+)?class\s+([A-Za-z_$][\w$]*)"""),
                "const" to Regex("""^(?:export\s+)?const\s+([A-Za-z_$][\w$]*)\s*="""),
            )
            "Rust" -> listOf(
                "fn" to Regex("""^(?:pub\s+)?(?:async\s+)?fn\s+([A-Za-z_][\w]*)"""),
                "struct" to Regex("""^(?:pub\s+)?(?:struct|enum|trait)\s+([A-Za-z_][\w]*)"""),
            )
            "Go" -> listOf(
                "func" to Regex("""^func\s+(?:\([^)]*\)\s*)?([A-Za-z_][\w]*)"""),
                "type" to Regex("""^type\s+([A-Za-z_][\w]*)"""),
            )
            else -> emptyList()
        }
        for ((kind, regex) in patterns) {
            val match = regex.find(trimmed) ?: continue
            return kind to match.groupValues[1]
        }
        return null
    }
}

class ProjectInfoTool(private val indexer: ProjectIndexer) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "project_info",
        description = "Detect the project type, build files, languages and entry points of the workspace.",
        schemaJson = Schema.obj(),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val info = indexer.info()
        if (info.fileCount == 0) {
            return ToolResult(
                ok = false,
                summary = "The workspace is empty",
                content = "No readable files in the approved folder. Ask the user to pick the project folder.",
                code = ErrorCode.NOT_FOUND,
            )
        }
        val body = buildString {
            appendLine("Languages: " + info.languages.entries.joinToString(", ") { "${it.key} (${it.value})" })
            appendLine("Files indexed: ${info.fileCount}, total ${info.totalBytes / 1024} KB")
            if (info.kinds.isNotEmpty()) appendLine("Looks like: ${info.kinds.joinToString(", ")}")
            if (info.buildFiles.isNotEmpty()) appendLine("Build files: ${info.buildFiles.joinToString(", ")}")
            if (info.entryPoints.isNotEmpty()) appendLine("Entry points: ${info.entryPoints.joinToString(", ")}")
            if (info.truncated) appendLine("(index hit its file limit; results are partial)")
        }
        return ToolResult(true, "${info.fileCount} files, ${info.languages.keys.take(3).joinToString("/")}", body)
    }
}

class SymbolSearchTool(private val indexer: ProjectIndexer) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "symbol_search",
        description = "Find where a function, class or type is defined across the workspace.",
        schemaJson = Schema.obj(
            "query" to Schema.str("Symbol name or part of it. Empty lists every symbol found"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val query = Args.string(args, "query", "") ?: ""
        val hits = indexer.symbols(query)
        if (hits.isEmpty()) {
            return ToolResult(true, "No symbol matched \"$query\"", "No definition matched \"$query\".")
        }
        return ToolResult(
            ok = true,
            summary = "${hits.size} definitions for \"$query\"",
            content = hits.joinToString("\n") { it.display },
        )
    }
}

class DependencyInspectTool(
    private val indexer: ProjectIndexer,
    private val files: FileStore,
) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "dependency_inspect",
        description = "Read the project's build files to list declared dependencies.",
        schemaJson = Schema.obj(),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val info = indexer.info()
        if (info.buildFiles.isEmpty()) {
            return ToolResult(true, "No build files found", "No known build file in the workspace root.")
        }
        val builder = StringBuilder()
        for (path in info.buildFiles.take(4)) {
            val text = runCatching { String(files.read(path, 60_000).bytes, Charsets.UTF_8) }.getOrNull()
                ?: continue
            val deps = text.lineSequence()
                .map { it.trim() }
                .filter { line ->
                    line.startsWith("implementation") || line.startsWith("api(") ||
                        line.startsWith("testImplementation") || line.contains("\"") && line.contains(":") &&
                        (line.contains("compile") || line.startsWith("dependencies"))
                }
                .take(40)
                .toList()
            builder.appendLine("== $path")
            deps.forEach { builder.appendLine(it) }
        }
        return ToolResult(
            ok = true,
            summary = "Dependencies from ${info.buildFiles.size} build file(s)",
            content = builder.toString().ifBlank { "No dependency lines matched." },
        )
    }
}
