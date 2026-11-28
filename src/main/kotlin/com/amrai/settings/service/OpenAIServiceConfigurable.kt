package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.OpenaiApiKey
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
        CredentialsStore.warmUp(OpenaiApiKey)
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<OpenAISettings>().state
                || isApiKeyModified()
    }

    override fun apply() {
        // Do not write an empty value while the initial load is still in flight.
        if (!isApiKeyPendingLoad()) {
            setCredential(OpenaiApiKey, component.getApiKey())
        }
        service<OpenAISettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.OPENAI)
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        component.dispose()
    }

    private fun isApiKeyModified(): Boolean {
        val current = component.getApiKey()
        val cached = CredentialsStore.getCachedCredential(OpenaiApiKey)
        return when {
            cached == null -> current != null
            current == null -> false
            else -> current != cached
        }
    }

    private fun isApiKeyPendingLoad(): Boolean =
        component.getApiKey() == null && CredentialsStore.getCachedCredential(OpenaiApiKey) != null
}
