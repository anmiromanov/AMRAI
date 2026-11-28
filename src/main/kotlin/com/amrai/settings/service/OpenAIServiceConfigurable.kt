package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore.CredentialKey.OpenaiApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.service.openai.OpenAISettings
import com.amrai.settings.service.openai.OpenAISettingsForm
import javax.swing.JComponent

class OpenAIServiceConfigurable : Configurable {

    private lateinit var component: OpenAISettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: OpenAI Service"
    }

    override fun createComponent(): JComponent {
        component = OpenAISettingsForm(service<OpenAISettings>().state)
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<OpenAISettings>().state
                || component.getApiKey() != getCachedCredential(OpenaiApiKey)
    }

    override fun apply() {
        setCredential(OpenaiApiKey, component.getApiKey())
        service<OpenAISettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.OPENAI)
    }

    override fun reset() {
        component.resetForm()
    }
}