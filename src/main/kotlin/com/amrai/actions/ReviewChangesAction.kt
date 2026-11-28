package com.amrai.actions

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.vcs.commit.CommitWorkflowUi
import com.amrai.completions.ConversationType
import com.amrai.conversations.message.Message
import com.amrai.toolwindow.chat.ChatToolWindowContentManager

class ReviewChangesAction : BaseCommitWorkflowAction() {

    override fun getTitle(commitWorkflowUi: CommitWorkflowUi): String {
        return if (commitWorkflowUi.getIncludedChanges().size > 1) "Review Changes"
        else "Review Change"
    }

    override fun performAction(
        project: Project,
        commitWorkflowUi: CommitWorkflowUi,
        gitDiff: String
    ) {
        project.service<ChatToolWindowContentManager>().sendMessageInNewTab(
            Message(
                buildString {
                    appendLine("Review the following changes:")
                    appendLine("```diff")
                    appendLine(gitDiff)
                    appendLine("```")
                }
            ).apply {
                referencedFilePaths = commitWorkflowUi.getIncludedChanges()
                    .mapNotNull { it.virtualFile?.path }
            }, ConversationType.REVIEW_CHANGES
        )
    }
}