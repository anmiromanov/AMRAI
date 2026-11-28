package com.amrai.ui.textarea.lookup.action.mcp

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.Icons
import com.amrai.mcp.McpSelectionResolver
import com.amrai.mcp.McpStatusBridge
import com.amrai.settings.mcp.McpServerDetailsState
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem

class McpServerActionItem(
    private val serverDetails: McpServerDetailsState
) : AbstractLookupActionItem() {

    override val displayName = serverDetails.name ?: "Unknown Server"
    override val icon = Icons.MCP

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        val conversationId = userInputPanel.getConversationId()
        if (conversationId == null) {
            val pendingTag = service<McpSelectionResolver>().toPendingTag(serverDetails)
            userInputPanel.addTag(pendingTag)
            return
        }

        service<McpStatusBridge>().attachServerAndUpdateUi(
            conversationId,
            serverDetails.id.toString(),
            serverDetails.name ?: "Unknown Server",
            userInputPanel
        )
    }
}
