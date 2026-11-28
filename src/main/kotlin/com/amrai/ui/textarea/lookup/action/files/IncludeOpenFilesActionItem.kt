package com.amrai.ui.textarea.lookup.action.files

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.settings.ProxyAISettingsService
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.FileTagDetails
import com.amrai.ui.textarea.isHiddenFileOrInHiddenDirectory
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem
import javax.swing.Icon

class IncludeOpenFilesActionItem : AbstractLookupActionItem() {
    override val displayName: String =
        CodeGPTBundle.get("suggestionActionItem.includeOpenFiles.displayName")
    override val icon: Icon? = null

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        val fileTags = userInputPanel.getSelectedTags().filterIsInstance<FileTagDetails>()
        val settingsService = project.service<ProxyAISettingsService>()
        project.service<FileEditorManager>().openFiles
            .filter { openFile ->
                settingsService.isVirtualFileVisible(openFile) &&
                        !openFile.isHiddenFileOrInHiddenDirectory() &&
                        fileTags.none { it.virtualFile == openFile }
            }
            .forEach {
                userInputPanel.addTag(FileTagDetails(it))
            }
    }
}
