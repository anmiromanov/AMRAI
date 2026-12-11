package com.amrai.actions

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.amrai.CodeGPTBundle

/**
 * Opens the image file chooser at most once per user gesture.
 *
 * The chooser is scheduled through [ApplicationManager.invokeLater] so that it is not opened from
 * inside a lookup selection callback, which can otherwise re-trigger the same action on some
 * platforms and show the dialog twice.
 */
object ImageFileChooser {

    private val supportedExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "svg")

    private var isShowing = false

    fun chooseImage(project: Project?, onSelected: (VirtualFile) -> Unit) {
        if (isShowing) {
            return
        }
        isShowing = true

        ApplicationManager.getApplication().invokeLater {
            try {
                FileChooser.chooseFiles(createDescriptor(), project, null)
                    .firstOrNull()
                    ?.let(onSelected)
            } finally {
                // Reset on the next event loop tick so that a duplicate callback queued by the
                // same click is ignored as well.
                ApplicationManager.getApplication().invokeLater {
                    isShowing = false
                }
            }
        }
    }

    private fun createDescriptor(): FileChooserDescriptor {
        return FileChooserDescriptor(true, false, false, false, false, false).apply {
            title = CodeGPTBundle.get("imageFileChooser.title")
            withFileFilter { file ->
                file.extension?.lowercase() in supportedExtensions
            }
        }
    }
}
