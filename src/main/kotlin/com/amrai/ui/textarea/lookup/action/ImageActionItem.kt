package com.amrai.ui.textarea.lookup.action

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.CodeGPTBundle
import com.amrai.CodeGPTKeys
import com.amrai.actions.ImageFileChooser
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.ImageTagDetails
import com.amrai.ui.textarea.header.tag.TagManager

/**
 * Action item for attaching images to chat messages.
 * Opens a file chooser dialog allowing users to select image files.
 */
class ImageActionItem(
    private val project: Project,
    private val tagManager: TagManager
) : AbstractLookupActionItem() {

    override val displayName = CodeGPTBundle.get("suggestionActionItem.attachImage.displayName")
    override val icon = AllIcons.FileTypes.Image

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        ImageFileChooser.chooseImage(project) { selectedFile ->
            storeImagePath(project, selectedFile.path)
            userInputPanel.addTag(ImageTagDetails(selectedFile.path))
        }
    }

    private fun storeImagePath(project: Project, path: String) {
        project.putUserData(CodeGPTKeys.IMAGE_ATTACHMENT_FILE_PATH, path)
    }
}
