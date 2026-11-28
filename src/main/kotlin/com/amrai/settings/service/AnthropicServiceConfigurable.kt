package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.AnthropicApiKey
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
        CredentialsStore.warmUp(AnthropicApiKey)
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<AnthropicSettings>().state
                || isApiKeyModified()
    }

    override fun apply() {
        // Do not write an empty value while the initial load is still in flight.
        if (!isApiKeyPendingLoad()) {
            setCredential(AnthropicApiKey, component.getApiKey())
        }
        service<AnthropicSettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.ANTHROPIC)
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        component.dispose()
    }

    private fun isApiKeyModified(): Boolean {
        val current = component.getApiKey()
        val cached = CredentialsStore.getCachedCredential(AnthropicApiKey)
        return when {
            cached == null -> current != null
            current == null -> false
            else -> current != cached
        }
    }

    private fun isApiKeyPendingLoad(): Boolean =
        component.getApiKey() == null && CredentialsStore.getCachedCredential(AnthropicApiKey) != null
}
