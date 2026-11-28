package com.amrai.ui.textarea.lookup.group

import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.Icons
import com.amrai.ui.textarea.lookup.DynamicLookupGroupItem
import com.amrai.ui.textarea.lookup.LookupActionItem
import com.amrai.ui.textarea.lookup.action.git.GitCommitActionItem
import com.amrai.ui.textarea.lookup.action.git.IncludeCurrentChangesActionItem
import com.amrai.util.GitUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.swing.Icon

class GitGroupItem(private val project: Project) : AbstractLookupGroupItem(), DynamicLookupGroupItem {

    override val displayName: String = CodeGPTBundle.get("suggestionGroupItem.git.displayName")
    override val icon: Icon = Icons.VCS

    override suspend fun getLookupItems(searchText: String): List<LookupActionItem> {
        return withContext(Dispatchers.Default) {
            GitUtil.getProjectRepository(project)?.let {
                val recentCommits = GitUtil.getAllRecentCommits(project, it, searchText)
                    .take(10)
                    .map { commit -> GitCommitActionItem(commit) }
                listOf(IncludeCurrentChangesActionItem()) + recentCommits
            } ?: emptyList()
        }
    }
}
