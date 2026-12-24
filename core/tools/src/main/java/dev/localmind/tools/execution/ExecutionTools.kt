package dev.localmind.tools.execution

import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import dev.localmind.tools.project.ProjectIndexer
import kotlinx.serialization.json.JsonObject

/** Shared plumbing: turn a task kind into a command for this project. */
class TaskCommands(
    private val indexer: ProjectIndexer,
    private val coordinator: ExecutionCoordinator,
) {

    suspend fun run(kind: TaskKind, explicitCommand: List<String>?): ToolResult {
        val project = indexer.info()
        val command = explicitCommand ?: defaultCommand(kind, project.buildFiles)
            ?: return ToolResult(
                ok = false,
                summary = "No ${kind.name.lowercase()} task known for this project",
                content = "No build file in the workspace maps to a ${kind.name.lowercase()} task. " +
                    "Ask the user which command runs it.",
                code = ErrorCode.UNAVAILABLE,
            )

        val result = coordinator.run(kind, command)
        return ToolResult(
            ok = result.passed,
            summary = "${kind.name.lowercase()}: ${result.summary} (${result.backend})",
            content = result.forModel(),
            code = when (result.state) {
                JobState.SUCCEEDED -> ErrorCode.NONE
                JobState.UNAVAILABLE -> ErrorCode.UNAVAILABLE
                JobState.TIMED_OUT -> ErrorCode.TIMEOUT
                JobState.CANCELLED -> ErrorCode.CANCELLED
                else -> ErrorCode.INTERNAL
            },
        )
    }

    fun defaultCommand(kind: TaskKind, buildFiles: List<String>): List<String>? {
        val names = buildFiles.map { it.substringAfterLast('/') }
        return when {
            names.any { it.startsWith("build.gradle") || it.startsWith("settings.gradle") } -> when (kind) {
                TaskKind.BUILD -> listOf("./gradlew", "assembleDebug")
                TaskKind.TEST -> listOf("./gradlew", "test")
                TaskKind.LINT -> listOf("./gradlew", "lint")
                TaskKind.CUSTOM -> null
            }
            "package.json" in names -> when (kind) {
                TaskKind.BUILD -> listOf("npm", "run", "build")
                TaskKind.TEST -> listOf("npm", "test")
                TaskKind.LINT -> listOf("npm", "run", "lint")
                TaskKind.CUSTOM -> null
            }
            "Cargo.toml" in names -> when (kind) {
                TaskKind.BUILD -> listOf("cargo", "build")
                TaskKind.TEST -> listOf("cargo", "test")
                TaskKind.LINT -> listOf("cargo", "clippy")
                TaskKind.CUSTOM -> null
            }
            "go.mod" in names -> when (kind) {
                TaskKind.BUILD -> listOf("go", "build", "./...")
                TaskKind.TEST -> listOf("go", "test", "./...")
                TaskKind.LINT -> listOf("go", "vet", "./...")
                TaskKind.CUSTOM -> null
            }
            names.any { it == "pyproject.toml" || it == "requirements.txt" } -> when (kind) {
                TaskKind.TEST -> listOf("python", "-m", "pytest", "-q")
                TaskKind.LINT -> listOf("python", "-m", "ruff", "check", ".")
                else -> null
            }
            else -> null
        }
    }
}

class BuildProjectTool(private val tasks: TaskCommands) : Tool {
    override val tier = Tier.CONFIRM_EXECUTION
    override val timeoutMs = 420_000L
    override val spec = ToolSpec(
        name = "build_project",
        description = "Run the project's build task through the execution backend and return the real exit code and output.",
        schemaJson = Schema.obj(
            "command" to Schema.str("Override the command, space separated. Omit to use the project default"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult =
        tasks.run(TaskKind.BUILD, splitCommand(Args.string(args, "command")))
}

class RunTestsTool(private val tasks: TaskCommands) : Tool {
    override val tier = Tier.CONFIRM_EXECUTION
    override val timeoutMs = 300_000L
    override val spec = ToolSpec(
        name = "run_tests",
        description = "Run the project's tests and return the exit code, stdout and stderr. " +
            "Never reports success without an exit code.",
        schemaJson = Schema.obj(
            "command" to Schema.str("Override the command, space separated"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult =
        tasks.run(TaskKind.TEST, splitCommand(Args.string(args, "command")))
}

class LintProjectTool(private val tasks: TaskCommands) : Tool {
    override val tier = Tier.CONFIRM_EXECUTION
    override val timeoutMs = 180_000L
    override val spec = ToolSpec(
        name = "lint_project",
        description = "Run the project's linter and return its output.",
        schemaJson = Schema.obj(
            "command" to Schema.str("Override the command, space separated"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult =
        tasks.run(TaskKind.LINT, splitCommand(Args.string(args, "command")))
}

class TestResultReadTool(private val registry: JobRegistry) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "test_result_read",
        description = "Read the last build or test result that was actually executed.",
        schemaJson = Schema.obj(),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val record = registry.latest()
            ?: return ToolResult(
                ok = false,
                summary = "No job has run",
                content = "No build or test has been executed in this session.",
                code = ErrorCode.NOT_FOUND,
            )
        val result = record.result
            ?: return ToolResult(false, "Job still running", "Job ${record.job.id} is ${record.state}.", ErrorCode.UNAVAILABLE)
        return ToolResult(
            ok = result.passed,
            summary = "${record.job.kind.name.lowercase()}: ${result.summary}",
            content = result.forModel(),
        )
    }
}

/** Splits a user-supplied command into argv. Shell syntax is refused, not escaped. */
internal fun splitCommand(raw: String?): List<String>? {
    if (raw.isNullOrBlank()) return null
    val forbidden = listOf("|", "&&", ";", ">", "<", "`", "$(", "\n")
    if (forbidden.any { raw.contains(it) }) {
        throw IllegalArgumentException(
            "Shell syntax is not allowed in a command. Give a plain command such as \"./gradlew test\".",
        )
    }
    return raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
}
