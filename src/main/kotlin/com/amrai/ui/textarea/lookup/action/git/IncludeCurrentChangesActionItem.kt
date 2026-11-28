package com.amrai.ui.textarea.lookup.action.git

import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.CurrentGitChangesTagDetails
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem
import javax.swing.Icon

class IncludeCurrentChangesActionItem : AbstractLookupActionItem() {

    override val displayName: String =
        CodeGPTBundle.get("suggestionActionItem.includeCurrentChanges.displayName")
    override val icon: Icon? = null

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(CurrentGitChangesTagDetails())
    }
}