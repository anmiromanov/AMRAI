package com.amrai.agent

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.ext.tool.ExitTool
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.agent.tools.*
import com.amrai.agent.tools.ide.*
import com.amrai.settings.hooks.HookManager
import com.amrai.settings.models.ModelSelection
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalType

internal object BuiltInToolRegistry {

    fun createMainAgentRegistry(
        project: Project,
        events: AgentEvents,
        sessionId: String,
        parentModelSelection: ModelSelection,
        hookManager: HookManager,
        approveToolCall: suspend (ToolApprovalRequest) -> Boolean,
        selectedTools: Set<ToolName>? = null,
        planMode: Boolean = false,
    ): ToolRegistry {
        val selected = selectedTools
            ?: if (planMode) ToolName.readOnly.toSet() + ToolName.BASH + ToolName.TASK
            else ToolName.entries.toSet()
        return ToolRegistry {
            val context = RegistrationContext(
                project = project,
                sessionId = sessionId,
                hookManager = hookManager,
                approveToolCall = approveToolCall,
                askUserEvents = events,
                parentModelSelection = parentModelSelection,
                planMode = planMode
            )
            createTools(selected, context).forEach { tool ->
                tool(PermissionEnforcingTool.wrap(tool, project, context.approveToolCall, planMode))
            }
        }
    }

    fun createSubagentRegistry(
        project: Project,
        sessionId: String,
        selected: Set<ToolName>,
        hookManager: HookManager,
        approveToolCall: suspend (ToolApprovalRequest) -> Boolean,
    ): ToolRegistry {
        val selectedTools = buildList {
            addAll(selected)
            addAll(ToolName.entries.filter { it.alwaysIncludeInSubagent })
        }.distinct()
        return ToolRegistry.Companion {
            val context = RegistrationContext(
                project = project,
                sessionId = sessionId,
                hookManager = hookManager,
                approveToolCall = approveToolCall
            )
            createTools(selectedTools, context).forEach { tool ->
                tool(PermissionEnforcingTool.wrap(tool, project, context.approveToolCall))
            }
        }
    }

    private fun createTools(
        selected: Collection<ToolName>,
        context: RegistrationContext
    ): List<Tool<*, *>> {
        return selected.flatMap { tool ->
            when (tool) {
                ToolName.READ -> listOf(
                    ReadTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.WRITE -> listOf(
                    WriteTool(context.project, context.sessionId, context.hookManager)
                )

                ToolName.EDIT -> listOf(
                    EditTool(context.project, context.sessionId, context.hookManager)
                )

                ToolName.BASH -> listOf(
                    BashTool(
                        project = context.project,
                        sessionId = context.sessionId,
                        hookManager = context.hookManager,
                        planMode = context.planMode
                    )
                )

                ToolName.BASH_OUTPUT -> listOf(
                    BashOutputTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.KILL_SHELL -> listOf(
                    KillShellTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.INTELLIJ_SEARCH -> listOf(
                    IntelliJSearchTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.REPO_MAP -> listOf(
                    RepoMapTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.DIAGNOSTICS -> listOf(
                    DiagnosticsTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.WEB_SEARCH -> listOf(
                    WebSearchTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.WEB_FETCH -> listOf(
                    WebFetchTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.MCP -> createMcpTools(context)
                ToolName.RESOLVE_LIBRARY_ID -> listOf(
                    ResolveLibraryIdTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.GET_LIBRARY_DOCS -> listOf(
                    GetLibraryDocsTool(
                        context.workingDirectory,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.LOAD_SKILL -> listOf(
                    ConfirmingLoadSkillTool(
                        LoadSkillTool(context.project, context.sessionId, context.hookManager),
                        context.project
                    ) { name, details ->
                        context.approveToolCall(
                            ToolApprovalRequest(ToolApprovalType.GENERIC, name, details)
                        )
                    }
                )

                ToolName.TASK -> {
                    val events = context.askUserEvents
                    val modelSelection = context.parentModelSelection
                    if (events != null && modelSelection != null) {
                        listOf(
                            TaskTool(
                                context.project,
                                context.sessionId,
                                modelSelection,
                                events,
                                context.hookManager,
                                planMode = context.planMode
                            )
                        )
                    } else {
                        emptyList()
                    }
                }

                ToolName.ASK_USER_QUESTION -> {
                    val events = context.askUserEvents
                    if (events != null) {
                        listOf(
                            AskUserQuestionTool(
                                context.workingDirectory,
                                context.sessionId,
                                context.hookManager,
                                events
                            )
                        )
                    } else {
                        emptyList()
                    }
                }

                ToolName.TODO_WRITE -> listOf(
                    TodoWriteTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.GET_RUN_CONFIGURATIONS -> listOf(
                    GetRunConfigurationsTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.EXECUTE_RUN_CONFIGURATION -> listOf(
                    ExecuteRunConfigurationTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.GET_RUN_OUTPUT -> listOf(
                    GetRunOutputTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.GET_DEBUG_SESSIONS -> listOf(
                    GetDebugSessionsTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.GET_BREAKPOINTS -> listOf(
                    GetBreakpointsTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.BREAKPOINT -> listOf(
                    BreakpointTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.DEBUG_SESSION_CONTROL -> listOf(
                    DebugSessionControlTool(
                        context.project,
                        context.sessionId,
                        context.hookManager
                    )
                )

                ToolName.EXIT -> listOf(ExitTool)
            }
        }
    }

    private fun createMcpTools(context: RegistrationContext): List<Tool<*, *>> {
        val mcpContext = context.project.service<AgentMcpContextService>().get(context.sessionId)
            ?: return emptyList()
        if (!mcpContext.hasSelection() || mcpContext.conversationId == null) {
            return emptyList()
        }
        return McpDynamicToolRegistry.createTools(mcpContext)
    }

    private data class RegistrationContext(
        val project: Project,
        val sessionId: String,
        val hookManager: HookManager,
        val approveToolCall: suspend (ToolApprovalRequest) -> Boolean,
        val askUserEvents: AgentEvents? = null,
        val parentModelSelection: ModelSelection? = null,
        val planMode: Boolean = false
    ) {
        val workingDirectory: String = project.basePath ?: System.getProperty("user.dir")
    }
}
