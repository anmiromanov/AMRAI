package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore.CredentialKey.AnthropicApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.service.anthropic.AnthropicSettings
import com.amrai.settings.service.anthropic.AnthropicSettingsForm
import javax.swing.JComponent

class AnthropicServiceConfigurable : Configurable {

    private lateinit var component: AnthropicSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: Anthropic Service"
    }

    override fun createComponent(): JComponent {
        component = AnthropicSettingsForm(service<AnthropicSettings>().state)
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<AnthropicSettings>().state
                || component.getApiKey() != getCachedCredential(AnthropicApiKey)
    }

    override fun apply() {
        setCredential(AnthropicApiKey, component.getApiKey())
        service<AnthropicSettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.ANTHROPIC)
    }

    override fun reset() {
        component.resetForm()
    }
}