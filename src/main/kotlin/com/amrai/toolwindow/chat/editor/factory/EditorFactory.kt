package com.amrai.toolwindow.chat.editor.factory

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffContext
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.openapi.application.invokeAndWaitIfNeeded
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.impl.ContextMenuPopupHandler
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColorUtil
import com.intellij.util.application
import com.intellij.util.ui.JBUI
import com.intellij.vcsUtil.VcsUtil.getVirtualFile
import com.amrai.CodeGPTKeys
import com.amrai.toolwindow.chat.editor.ResponseEditorPanel
import com.amrai.toolwindow.chat.editor.ToolWindowEditorFileDetails
import com.amrai.toolwindow.chat.editor.diff.DiffSyncManager
import com.amrai.toolwindow.chat.parser.ReplaceWaiting
import com.amrai.toolwindow.chat.parser.SearchReplace
import com.amrai.toolwindow.chat.parser.SearchWaiting
import com.amrai.toolwindow.chat.parser.Segment
import com.amrai.util.EditorUtil
import com.amrai.util.file.FileUtil
import javax.swing.JComponent

object EditorFactory {

    private val logger = thisLogger()

    fun createEditor(project: Project, segment: Segment): EditorEx {
        val content = segment.content
        val languageMapping = FileUtil.findLanguageExtensionMapping(segment.language)
        val isDiffType = isDiffType(segment, content)
        return invokeAndWaitIfNeeded {
            val editor = if (isDiffType) {
                createDiffEditor(project, segment)
                    ?: EditorUtil.createEditor(project, languageMapping.value, content)
            } else {
                EditorUtil.createEditor(project, languageMapping.value, content)
            } as EditorEx
            segment.filePath?.let { filePath ->
                application.executeOnPooledThread {
                    CodeGPTKeys.TOOLWINDOW_EDITOR_FILE_DETAILS.set(
                        editor,
                        ToolWindowEditorFileDetails(filePath, getVirtualFile(filePath))
                    )
                }
                DiffSyncManager.registerEditor(filePath, editor)
            }
            editor
        }
    }

    fun configureEditor(editor: EditorEx, headerComponent: JComponent? = null) {
        editor.permanentHeaderComponent = headerComponent
        editor.headerComponent = null

        val diffKind = editor.editorKind == EditorKind.DIFF
        editor.settings.apply {
            additionalColumnsCount = 0
            additionalLinesCount = 0
            isAdditionalPageAtBottom = false
            isVirtualSpace = false
            isUseSoftWraps = !diffKind
            isLineNumbersShown = diffKind
            isLineMarkerAreaShown = diffKind
        }
        editor.gutterComponentEx.apply {
            isVisible = diffKind
            parent.isVisible = diffKind
        }

        if (!diffKind) {
            editor.scrollPane.horizontalScrollBarPolicy = javax.swing.JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        }

        editor.contentComponent.border = JBUI.Borders.emptyLeft(4)
        editor.setBorder(JBUI.Borders.customLine(ColorUtil.fromHex("#48494b")))
        editor.installPopupHandler(
            ContextMenuPopupHandler.Simple(
                ComponentFactory.createEditorActionGroup(editor)
            )
        )
    }

    private fun createDiffEditor(project: Project, segment: Segment): EditorEx? {
        val filePath = segment.filePath
        if (filePath == null) {
            logger.warn("Cannot create diff editor for non-existent path")
            return null
        }

        // Run on the EDT (createEditor is invoked via invokeAndWaitIfNeeded); avoid blocking
        // the EDT on a pooled thread which can deadlock under the 2026.1 threading model.
        val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(filePath)
            ?: return null
        val leftContent = DiffContentFactory.getInstance().create(project, virtualFile)

        val rightContentDoc = EditorFactory.getInstance()
            .createDocument(StringUtil.convertLineSeparators(EditorUtil.getFileContent(virtualFile)))
        rightContentDoc.setReadOnly(false)

        val rightContent =
            DiffContentFactory.getInstance().create(project, rightContentDoc, virtualFile)
        val diffRequest = SimpleDiffRequest(
            "Code Diff",
            listOf(leftContent, rightContent),
            listOf("Original", "Modified")
        )

        val diffViewer = UnifiedDiffViewer(MyDiffContext(project), diffRequest)
        ResponseEditorPanel.RESPONSE_EDITOR_DIFF_VIEWER_KEY.set(diffViewer.editor, diffViewer)
        return diffViewer.editor
    }

    private fun isDiffType(segment: Segment, content: String): Boolean {
        return segment is ReplaceWaiting
                || segment is SearchWaiting
                || segment is SearchReplace
                || content.startsWith("<<<")
    }
}

private class MyDiffContext(private val prj: Project?) : DiffContext() {
    private val data = UserDataHolderBase()
    override fun getProject(): Project? = prj
    override fun isFocusedInWindow(): Boolean = false
    override fun isWindowFocused(): Boolean = false
    override fun requestFocusInWindow() {}
    override fun <T : Any?> getUserData(key: Key<T>): T? = data.getUserData(key)
    override fun <T : Any?> putUserData(key: Key<T>, value: T?) {
        data.putUserData(key, value)
    }
}
