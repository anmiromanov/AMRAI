package com.amrai.settings.service

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.Configurable
import com.amrai.completions.llama.LlamaServerAgent
import com.amrai.settings.service.llama.LlamaSettings
import com.amrai.settings.service.llama.form.LlamaSettingsForm
import javax.swing.JComponent

class LlamaServiceConfigurable : Configurable, Disposable {

    private var form: LlamaSettingsForm? = null

    override fun getDisplayName(): String {
        return "AMRAI: Llama"
    }

    override fun createComponent(): JComponent? {
        if (form == null) {
            form = LlamaSettingsForm(LlamaSettings.getCurrentState())

            ApplicationManager.getApplication().getService(LlamaServerAgent::class.java)
                .setSettingsForm(form)
        }
        return form
    }

    override fun isModified(): Boolean {
        val currentForm = form ?: return false
        return LlamaSettings.getInstance().isModified(currentForm)
    }

    override fun apply() {
        val currentForm = form ?: return
        LlamaSettings.getInstance().loadState(currentForm.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.LLAMA_CPP)
    }

    override fun reset() {
        form?.resetForm(LlamaSettings.getCurrentState())
    }

    override fun dispose() {
        form = null
    }
}