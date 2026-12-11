package com.amrai.agent

import com.agentclientprotocol.model.PlanEntry
import com.amrai.agent.history.CheckpointRef
import com.amrai.agent.tools.AskUserQuestionTool
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.agent.AgentCreditsEvent
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import java.util.UUID

interface AgentEvents {
    fun onTextReceived(text: String) {}
    fun onThinkingReceived(text: String) {}
    fun onPlanUpdated(entries: List<PlanEntry>) {}
    fun onAgentCompleted(agentId: String) {}
    fun onToolStarting(id: String, toolName: String, args: Any?) {}
    fun onToolCompleted(id: String?, toolName: String, result: Any?) {}
    fun onSubAgentToolStarting(parentId: String, toolName: String, args: Any?): String? = null
    fun onSubAgentToolCompleted(
        parentId: String,
        childId: String?,
        toolName: String,
        result: Any?
    ) {
    }

    fun onRetry(attempt: Int, maxAttempts: Int) {}
    fun onRetrySucceeded() {}
    fun onRunCheckpointUpdated(runMessageId: UUID, ref: CheckpointRef?) {}
    fun onQueuedMessagesResolved(message: MessageWithContext? = null)
    fun onTokenUsageAvailable(tokenUsage: Long) {}
    fun onUsageAvailable(event: AgentUsageEvent) {
        onTokenUsageAvailable(event.usedTokens)
    }
    fun onContextUsageUpdated(usedTokens: Long, limitTokens: Long, compressed: Boolean) {}
    fun onRuntimeOptionsUpdated() {}
    fun onSessionInfoUpdated(title: String?, updatedAt: String? = null) {}
    fun onCreditsAvailable(event: AgentCreditsEvent) {}
    fun onAgentException(provider: ServiceType, throwable: Throwable) {}
    fun onHistoryCompressionStateChanged(isCompressing: Boolean) {}

    suspend fun approveToolCall(request: ToolApprovalRequest): Boolean = false

    suspend fun askUserQuestions(model: AskUserQuestionTool.AskUserQuestionsModel): Map<String, String> =
        emptyMap()
}
