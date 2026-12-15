package com.amrai.settings.prompts

import com.intellij.openapi.Disposable
import com.intellij.openapi.options.Configurable
import com.amrai.actions.editor.EditorActionsUtil
import com.amrai.settings.prompts.form.PromptsForm
import javax.swing.JComponent

class PromptsConfigurable : Configurable, Disposable {

    private lateinit var component: PromptsForm

    override fun getDisplayName(): String {
        return "AMRAI: Prompts"
    }

    override fun createComponent(): JComponent {
        component = PromptsForm()
        return component.createPanel()
    }

    override fun isModified(): Boolean {
        return component.isModified()
    }

    override fun apply() {
        component.applyChanges()
        EditorActionsUtil.refreshActions()
    }

    override fun reset() {
        component.resetChanges()
    }

    override fun disposeUIResources() {
        dispose()
    }

    override fun dispose() {
        if (::component.isInitialized) {
            component.dispose()
        }
    }
}