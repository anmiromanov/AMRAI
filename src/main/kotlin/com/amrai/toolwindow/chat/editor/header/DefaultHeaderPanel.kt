package com.amrai.toolwindow.chat.editor.header

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.toolbarLayout.ToolbarLayoutStrategy
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.JBMenuItem
import com.intellij.openapi.ui.JBPopupMenu
import com.intellij.util.ui.JBUI
import com.amrai.CodeGPTBundle
import com.amrai.completions.AutoApplyParameters
import com.amrai.completions.CancellableRequest
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType.INCEPTION
import com.amrai.settings.service.ServiceType.PROXYAI
import com.amrai.toolwindow.chat.editor.ResponseEditorPanel
import com.amrai.toolwindow.chat.editor.actions.*
import com.amrai.util.EditorUtil
import com.amrai.util.StringUtil
import javax.swing.JPanel

class DefaultHeaderPanel(config: HeaderConfig) : HeaderPanel(config) {

    companion object {
        private val logger = thisLogger()
    }

    private val loadingPanel = LoadingPanel(
        CodeGPTBundle.get("toolwindow.chat.editor.diff.thinking")
    ) {
        handleDone()
    }

    init {
        setupUI()
    }

    override fun initializeRightPanel(rightPanel: JPanel) {
        if (config.loading) {
            rightPanel.add(loadingPanel)
        } else {
            rightPanel.add(createHeaderActions().component)
        }
    }

    fun setLoading(
        request: CancellableRequest? = null,
        label: String = CodeGPTBundle.get("toolwindow.chat.editor.diff.applying")
    ) {
        loadingPanel.setText(label)
        loadingPanel.setRequest(request)

        runInEdt {
            setRightPanelComponent(loadingPanel)
        }
    }

    fun handleDone() {
        runInEdt {
            setRightPanelComponent(createHeaderActions().component)
        }
    }

    private fun createHeaderActions(): ActionToolbar {
        val editor = config.editorEx
        val project = config.project
        val actionGroup = DefaultActionGroup("EDITOR_TOOLBAR_ACTION_GROUP", false)
        if (config.readOnly) {
            actionGroup.add(CopyAction(editor))
        } else {
            actionGroup.add(AutoApplyAction(project, editor, config.filePath, virtualFile) {
                handleApply(project, editor)
            })
            actionGroup.add(CopyAction(editor))
            actionGroup.addSeparator()
            actionGroup.add(createGearAction())
        }
        return createToolbar(actionGroup)
    }

    private fun handleApply(project: Project, editor: EditorEx) {
        try {
            val file = virtualFile
                ?: EditorUtil.getSelectedEditor(project)?.virtualFile
                ?: throw IllegalStateException("Could not find file")
            val responseEditorPanel = editor.component.parent as? ResponseEditorPanel
                ?: throw IllegalStateException("Could not find editor panel")

            val directApplyThreshold = 0.85
            val coefficient =
                StringUtil.getDiceCoefficient(editor.document.text, EditorUtil.getFileContent(file))
            if (coefficient > directApplyThreshold) {
                responseEditorPanel.createDiffEditorForDirectApply(
                    EditorUtil.getFileContent(file),
                    editor.document.text,
                    file
                )
                return
            }

            val modelSelection = service<ModelSettings>()
                .getModelSelectionForFeature(FeatureType.AUTO_APPLY)
            val params = AutoApplyParameters(editor.document.text, file)
            if (listOf(PROXYAI, INCEPTION).any { it == modelSelection.provider }) {
                responseEditorPanel.applyCode(params, this)
            } else {
                responseEditorPanel.applyCodeAsync(editor.document.text, file, editor, this)
            }
        } catch (e: Exception) {
            logger.error(e.message, e)
        }
    }

    private fun createToolbar(actionGroup: ActionGroup): ActionToolbar {
        val toolbar = ActionManager.getInstance()
            .createActionToolbar("NAVIGATION_BAR_TOOLBAR", actionGroup, true)
        toolbar.layoutStrategy = ToolbarLayoutStrategy.NOWRAP_STRATEGY
        toolbar.targetComponent = this
        toolbar.component.border = JBUI.Borders.empty()
        return toolbar
    }

    private fun createGearActionsMenu(): JBPopupMenu {
        val editor = config.editorEx
        val menu = JBPopupMenu()
        menu.add(JBMenuItem(DiffAction(editor, menu.location)))
        menu.add(JBMenuItem(ReplaceSelectionAction(editor, menu.location)))
        menu.add(JBMenuItem(InsertAtCaretAction(editor, menu.location)))
        menu.add(JBMenuItem(EditAction(editor)))
        menu.add(JBMenuItem(NewFileAction(editor, config.language)))
        return menu
    }

    private fun createGearAction(): AnAction {
        return object : AnAction("Editor Actions", "Editor actions", AllIcons.General.GearPlain) {
            override fun actionPerformed(e: AnActionEvent) {
                val inputEvent = e.inputEvent
                if (inputEvent != null) {
                    createGearActionsMenu().show(inputEvent.component, 0, 0)
                }
            }
        }
    }
}
