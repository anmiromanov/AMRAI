package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.MistralApiKey
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.service.mistral.MistralSettings
import com.amrai.settings.service.mistral.MistralSettingsForm
import javax.swing.JComponent

class MistralServiceConfigurable : Configurable {

    private lateinit var component: MistralSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: Mistral Service"
    }

    override fun createComponent(): JComponent {
        component = MistralSettingsForm(service<MistralSettings>().state)
        CredentialsStore.warmUp(MistralApiKey)
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<MistralSettings>().state
                || isApiKeyModified()
    }

    override fun apply() {
        // Do not write an empty value while the initial load is still in flight.
        if (!isApiKeyPendingLoad()) {
            setCredential(MistralApiKey, component.getApiKey())
        }
        service<MistralSettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.MISTRAL)
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        component.dispose()
    }

    private fun isApiKeyModified(): Boolean {
        val current = component.getApiKey()
        val cached = CredentialsStore.getCachedCredential(MistralApiKey)
        return when {
            cached == null -> current != null
            current == null -> false
            else -> current != cached
        }
    }

    private fun isApiKeyPendingLoad(): Boolean =
        component.getApiKey() == null && CredentialsStore.getCachedCredential(MistralApiKey) != null
}
