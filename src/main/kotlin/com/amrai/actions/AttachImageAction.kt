package com.amrai.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.amrai.CodeGPTBundle
import com.amrai.CodeGPTKeys
import com.amrai.toolwindow.chat.ui.textarea.AttachImageNotifier

class AttachImageAction : AnAction(
    CodeGPTBundle.get("action.attachImage"),
    CodeGPTBundle.get("action.attachImageDescription"),
    AllIcons.FileTypes.Image
) {

    override fun actionPerformed(e: AnActionEvent) {
        ImageFileChooser.chooseImage(e.project) { file ->
            e.project?.let { project ->
                CodeGPTKeys.IMAGE_ATTACHMENT_FILE_PATH[project] = file.path
                project.messageBus
                    .syncPublisher(AttachImageNotifier.IMAGE_ATTACHMENT_FILE_PATH_TOPIC)
                    .imageAttached(file.path)
            }
        }
    }
}
