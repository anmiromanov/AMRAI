package com.amrai.toolwindow.agent.ui.approval

import com.intellij.openapi.project.Project
import com.amrai.toolwindow.agent.ui.SimpleAgentApprovalPanel
import javax.swing.JPanel

interface ApprovalPanelFactory {
    fun create(
        project: Project,
        request: ToolApprovalRequest,
        onApprove: (decision: ApprovalDecision) -> Unit,
        onReject: () -> Unit
    ): JPanel
}

object DefaultApprovalPanelFactory : ApprovalPanelFactory {
    override fun create(
        project: Project,
        request: ToolApprovalRequest,
        onApprove: (decision: ApprovalDecision) -> Unit,
        onReject: () -> Unit
    ): JPanel {
        val alwaysAllowRule =
            ApprovalRuleFormatter.format(request.toolName, request.target, project.basePath)
        return when (request.type) {
            ToolApprovalType.BASH ->
                BashApprovalPanel(project, request, alwaysAllowRule, onApprove, onReject)

            ToolApprovalType.WRITE ->
                WriteApprovalPanel(project, request, alwaysAllowRule, onApprove, onReject)

            ToolApprovalType.EDIT ->
                EditApprovalPanel(project, request, alwaysAllowRule, onApprove, onReject)

            ToolApprovalType.GENERIC -> SimpleAgentApprovalPanel(
                request.title,
                request.details,
                alwaysAllowRule,
                onApprove,
                onReject
            )
        }
    }
}
