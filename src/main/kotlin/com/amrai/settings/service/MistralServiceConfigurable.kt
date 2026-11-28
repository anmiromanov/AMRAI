package com.amrai.settings.service

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore.CredentialKey.MistralApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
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
        return component.form
    }

    override fun isModified(): Boolean {
        return component.getCurrentState() != service<MistralSettings>().state
                || component.getApiKey() != getCachedCredential(MistralApiKey)
    }

    override fun apply() {
        setCredential(MistralApiKey, component.getApiKey())
        service<MistralSettings>().loadState(component.getCurrentState())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.MISTRAL)
    }

    override fun reset() {
        component.resetForm()
    }
}