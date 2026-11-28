package com.amrai.settings.service

import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.InceptionApiKey
import com.amrai.settings.service.inception.InceptionSettingsForm
import javax.swing.JComponent

class InceptionServiceConfigurable : Configurable {

    private lateinit var component: InceptionSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: Inception Service"
    }

    override fun createComponent(): JComponent {
        component = InceptionSettingsForm()
        component.setApiKey(CredentialsStore.getCredential(InceptionApiKey))
        return component.getForm()
    }

    override fun isModified(): Boolean {
        return component.getApiKey() != CredentialsStore.getCredential(InceptionApiKey)
    }

    override fun apply() {
        CredentialsStore.setCredential(InceptionApiKey, component.getApiKey())
        ModelReplacementDialog.showDialogIfNeeded(ServiceType.INCEPTION)
    }

    override fun reset() {
        component.setApiKey(CredentialsStore.getCredential(InceptionApiKey))
    }
}
