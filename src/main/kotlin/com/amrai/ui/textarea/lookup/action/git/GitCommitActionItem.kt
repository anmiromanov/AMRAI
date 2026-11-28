package com.amrai.ui.textarea.lookup.action.git

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.GitCommitTagDetails
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem
import git4idea.GitCommit

class GitCommitActionItem(
    private val gitCommit: GitCommit,
) : AbstractLookupActionItem() {

    val description: String = gitCommit.id.asString().take(6)

    override val displayName: String = gitCommit.subject
    override val icon = AllIcons.Vcs.CommitNode

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(GitCommitTagDetails(gitCommit.id.asString(), gitCommit.fullMessage))
    }
}
