package com.amrai.agent.plan

import com.amrai.agent.ToolName
import com.amrai.agent.tools.BashTool
import com.amrai.agent.tools.ToolPermissionDeniedException

/**
 * Heuristic read-only policy for Plan Mode. The real guarantee is the OS sandbox;
 * this only blocks obvious mutations at the execution boundary.
 */
object PlanModePolicy {

    internal const val BLOCKED_MESSAGE = "Blocked by Plan Mode: only read-only operations are allowed"

    private val allowedFirstCommands = setOf(
        "ls", "cat", "head", "tail", "rg", "grep", "wc", "find"
    )
    private val allowedGitSubcommands = setOf("status", "diff", "log", "show")
    private val forbiddenFindFlags = setOf("-delete", "-exec", "-ok")
    private val shellOperators = listOf("&&", "||", ";", "|", ">", "<", "`", "$(", "\n", "\r", "&")

    fun isToolAllowed(tool: ToolName): Boolean {
        // Task is a delegation tool; its subagents are forced to read-only by TaskTool.
        return tool == ToolName.BASH || tool == ToolName.TASK || tool in ToolName.readOnly
    }

    fun isCommandAllowed(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return false
        if (shellOperators.any { trimmed.contains(it) }) return false

        val tokens = trimmed.split(Regex("\\s+"))
        val first = tokens.first()
        return when {
            first == "git" -> tokens.getOrNull(1) in allowedGitSubcommands
            first == "find" -> tokens.none { it in forbiddenFindFlags }
            else -> first in allowedFirstCommands
        }
    }

    fun assertAllowed(toolName: String, args: Any?) {
        val tool = ToolName.fromString(toolName)
            ?: throw ToolPermissionDeniedException("$BLOCKED_MESSAGE (unknown tool '$toolName')")
        if (!isToolAllowed(tool)) {
            throw ToolPermissionDeniedException("$BLOCKED_MESSAGE ($toolName)")
        }
        if (tool == ToolName.BASH && args is BashTool.Args && !isCommandAllowed(args.command)) {
            throw ToolPermissionDeniedException("$BLOCKED_MESSAGE (shell command is not read-only)")
        }
    }
}
