package com.amrai.settings.service.ollama

import com.intellij.openapi.options.Configurable
import com.amrai.settings.service.ModelReplacementDialog
import com.amrai.settings.service.ServiceType
import javax.swing.JComponent

class OllamaSettingsConfigurable : Configurable {

    private lateinit var component: OllamaSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: Ollama Service"
    }

    override fun createComponent(): JComponent {
        component = OllamaSettingsForm()
        return component.getForm()
    }

    override fun isModified(): Boolean {
        return component.isModified()
    }

    override fun apply() {
        component.applyChanges()

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.OLLAMA)
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        component.dispose()
    }
}