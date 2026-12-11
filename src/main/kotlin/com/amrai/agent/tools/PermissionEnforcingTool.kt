package com.amrai.agent.tools

import ai.koog.agents.core.tools.Tool
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.agent.ToolName
import com.amrai.agent.ToolSpecs
import com.amrai.agent.plan.PlanModePolicy
import com.amrai.agent.tools.ide.BreakpointTool
import com.amrai.agent.tools.ide.DebugSessionControlTool
import com.amrai.agent.tools.ide.ExecuteRunConfigurationTool
import com.amrai.settings.ProxyAISettingsService
import com.amrai.settings.ToolPermissionPolicy.Decision
import com.amrai.toolwindow.agent.ui.approval.BashPayload
import com.amrai.toolwindow.agent.ui.approval.EditPayload
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalType
import com.amrai.toolwindow.agent.ui.approval.WritePayload

class ToolPermissionDeniedException(message: String) : RuntimeException(message)

/**
 * Single enforcement point for allow/ask/deny permissions. Koog turns thrown exceptions
 * into failed tool results for the agent, so denied tools never execute.
 */
class PermissionEnforcingTool private constructor(
    private val delegate: Tool<Any?, Any?>,
    private val project: Project,
    private val approve: suspend (ToolApprovalRequest) -> Boolean,
    private val planMode: Boolean = false,
) : Tool<Any?, Any?>(
    argsType = delegate.argsType,
    resultType = delegate.resultType,
    descriptor = delegate.descriptor,
) {
    companion object {
        fun wrap(
            tool: Tool<*, *>,
            project: Project,
            approve: suspend (ToolApprovalRequest) -> Boolean,
            planMode: Boolean = false,
        ): Tool<*, *> {
            @Suppress("UNCHECKED_CAST")
            return PermissionEnforcingTool(tool as Tool<Any?, Any?>, project, approve, planMode)
        }
    }

    override suspend fun execute(args: Any?): Any? {
        if (planMode) {
            // Guard runs before approval so a mutation never shows a pointless diff.
            PlanModePolicy.assertAllowed(delegate.name, args)
        }
        val settings = project.service<ProxyAISettingsService>()
        if (!settings.isLegacyPermissionEnforcement()) {
            enforce(args, settings)
        }
        return delegate.execute(args)
    }

    private suspend fun enforce(args: Any?, settings: ProxyAISettingsService) {
        val isMcp = delegate is McpAgentToolMarker
        var decision = settings.evaluateToolPermission(delegate.name, permissionTargets(args))
        if (decision == Decision.NONE) {
            decision = ToolName.defaultDecisionFor(delegate.name, isMcp)
        }
        when (decision) {
            Decision.DENY -> throw ToolPermissionDeniedException(
                "Access denied by permissions.deny for ${delegate.name}"
            )

            Decision.ASK -> if (!approve(approvalRequest(args))) {
                throw ToolPermissionDeniedException("User rejected ${delegate.name}")
            }

            Decision.ALLOW, Decision.NONE -> Unit
        }
    }

    private fun permissionTargets(args: Any?): List<String> {
        val targets = when (args) {
            is ReadTool.Args -> listOf(args.filePath)
            is WriteTool.Args -> listOf(args.filePath)
            is EditTool.Args -> listOf(args.filePath)
            is DiagnosticsTool.Args -> listOf(args.filePath)
            is BashTool.Args -> listOf(args.command)
            is WebFetchTool.Args -> listOf(args.url)
            is BreakpointTool.Args -> listOf(args.filePath)
            is DebugSessionControlTool.Args -> listOfNotNull(args.filePath, args.sessionName)
            else -> emptyList()
        }
        return targets.ifEmpty { listOf(delegate.name) }
    }

    private fun approvalRequest(args: Any?): ToolApprovalRequest = when (args) {
        is WriteTool.Args -> ToolApprovalRequest(
            ToolApprovalType.WRITE,
            "Write",
            "Path: ${args.filePath}\nBytes: ${args.content.toByteArray().size}",
            WritePayload(args.filePath, args.content),
            toolName = delegate.name,
            target = args.filePath
        )

        is EditTool.Args -> ToolApprovalRequest(
            ToolApprovalType.EDIT,
            "Edit",
            args.shortDescription,
            EditPayload(args.filePath, args.oldString, args.newString, args.replaceAll),
            toolName = delegate.name,
            target = args.filePath
        )

        is BashTool.Args -> ToolApprovalRequest(
            ToolApprovalType.BASH,
            "Run shell command?",
            args.command,
            BashPayload(args.command, args.description),
            toolName = delegate.name,
            target = args.command
        )

        is ExecuteRunConfigurationTool.Args -> ToolApprovalRequest(
            ToolApprovalType.GENERIC,
            "Execute Run Configuration",
            buildString {
                append("Configuration: ")
                append(args.configurationName)
                append("\n")
                append("Executor: ")
                append(args.executorName)
                args.projectPath?.let {
                    append("\n")
                    append("Project: ")
                    append(it)
                }
            }
        )

        is BreakpointTool.Args -> ToolApprovalRequest(
            ToolApprovalType.GENERIC,
            when ((args.action ?: "create").lowercase()) {
                "delete" -> "Remove Breakpoint"
                "edit" -> "Edit Breakpoint"
                else -> "Add Breakpoint"
            },
            buildString {
                append("File: ")
                append(args.filePath)
                append("\nLine: ")
                append(args.line)
                args.breakpointType?.takeIf { it.isNotBlank() }?.let {
                    append("\nType: ")
                    append(it)
                }
                args.condition?.takeIf { it.isNotBlank() }?.let {
                    append("\nCondition: ")
                    append(it)
                }
            }
        )

        is DebugSessionControlTool.Args -> ToolApprovalRequest(
            ToolApprovalType.GENERIC,
            "Debug Session Control",
            buildString {
                append("Action: ")
                append(args.action)
                args.sessionName?.takeIf { it.isNotBlank() }?.let {
                    append("\nSession: ")
                    append(it)
                }
                args.filePath?.takeIf { it.isNotBlank() }?.let {
                    append("\nFile: ")
                    append(it)
                }
                args.line?.let {
                    append("\nLine: ")
                    append(it)
                }
            }
        )

        else -> ToolApprovalRequest(
            ToolSpecs.approvalTypeFor(delegate.name),
            "Allow ${delegate.name}?",
            args?.toString().orEmpty(),
            toolName = delegate.name,
            target = delegate.name.takeIf { delegate is McpAgentToolMarker }
        )
    }
}
