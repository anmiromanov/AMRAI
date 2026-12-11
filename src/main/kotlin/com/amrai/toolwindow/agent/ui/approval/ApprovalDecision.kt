package com.amrai.toolwindow.agent.ui.approval

sealed interface ApprovalDecision {
    data object Once : ApprovalDecision
    data object Session : ApprovalDecision
    data class Always(val rule: String) : ApprovalDecision
}
