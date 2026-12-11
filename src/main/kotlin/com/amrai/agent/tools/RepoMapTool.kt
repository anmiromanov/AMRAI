package com.amrai.agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.JSONSerializer
import com.intellij.openapi.project.Project
import com.amrai.agent.outline.RepoMapBuilder
import com.amrai.settings.hooks.HookManager
import com.amrai.tokens.truncateToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/**
 * Returns a compact, token-budgeted map of the project (directories, files, declarations).
 */
class RepoMapTool(
    private val project: Project,
    sessionId: String,
    hookManager: HookManager,
) : BaseTool<RepoMapTool.Args, RepoMapTool.Result>(
    workingDirectory = project.basePath ?: System.getProperty("user.dir"),
    name = NAME,
    description = """
        Returns a compact repository map: directories, files and their declarations (classes, functions)
        within a token budget. Use it to understand project structure before reading files.

        - Only source files are included; build output and ignored paths are skipped
        - Output is deterministic, grouped by directory
        - Declarations come from a lightweight scan, so signatures are approximate
        - For a full outline of one file, use Read with mode="outline"
    """.trimIndent(),
    argsClass = Args::class,
    resultClass = Result::class,
    hookManager = hookManager,
    sessionId = sessionId,
) {

    companion object {
        const val NAME = "RepoMap"
    }

    @Serializable
    data class Args(
        @property:LLMDescription(
            "Optional path relative to the project root to limit the map to a directory or file."
        )
        val path: String? = null,

        @property:LLMDescription(
            "Optional file extension filter, e.g. 'kt', 'java', 'py'. Common names like 'kotlin' work too."
        )
        val fileType: String? = null,

        @property:LLMDescription(
            "Token budget for the map. Default: ${RepoMapBuilder.DEFAULT_MAX_TOKENS}."
        )
        val maxTokens: Int? = null,
    )

    @Serializable
    data class Result(
        val map: String,
        val fileCount: Int,
        val symbolCount: Int,
        val tokenCount: Int,
        val truncated: Boolean,
    )

    override suspend fun doExecute(args: Args): Result = withContext(Dispatchers.Default) {
        val repoMap = RepoMapBuilder(project).build(
            path = args.path,
            fileType = args.fileType,
            maxTokens = args.maxTokens ?: RepoMapBuilder.DEFAULT_MAX_TOKENS,
        )
        Result(
            map = repoMap.text,
            fileCount = repoMap.fileCount,
            symbolCount = repoMap.symbolCount,
            tokenCount = repoMap.tokenCount,
            truncated = repoMap.truncated,
        )
    }

    override fun createDeniedResult(originalArgs: Args, deniedReason: String): Result =
        Result(map = deniedReason, fileCount = 0, symbolCount = 0, tokenCount = 0, truncated = false)

    override fun encodeResultToString(result: Result, serializer: JSONSerializer): String {
        val header = buildString {
            appendLine("Repository map: ${result.fileCount} files, ${result.symbolCount} declarations, " +
                "~${result.tokenCount} tokens" + if (result.truncated) " (truncated to fit budget)" else "")
            if (result.map.isNotBlank()) {
                appendLine()
                append(result.map)
            }
        }.trimEnd()
        return header.truncateToolResult()
    }
}
