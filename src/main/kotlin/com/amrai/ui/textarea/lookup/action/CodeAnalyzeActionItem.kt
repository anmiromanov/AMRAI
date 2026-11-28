package com.amrai.ui.textarea.lookup.action

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.CodeAnalyzeTagDetails
import com.amrai.ui.textarea.header.tag.EditorTagDetails
import com.amrai.ui.textarea.header.tag.FileTagDetails
import com.amrai.ui.textarea.header.tag.TagDetails
import com.amrai.ui.textarea.header.tag.TagManager

class CodeAnalyzeActionItem(
    private val tagManager: TagManager
) : AbstractLookupActionItem() {

    override val displayName: String = CodeGPTBundle.get("suggestionGroupItem.codeAnalyze.displayName")
    override val icon = AllIcons.Actions.DependencyAnalyzer
    override val enabled: Boolean
        get() = tagManager.getTags().none { it is CodeAnalyzeTagDetails } &&
                tagManager.getTags().any { it is FileTagDetails || it is EditorTagDetails }


    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(CodeAnalyzeTagDetails())
    }
}