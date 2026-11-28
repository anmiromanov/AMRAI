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
        CredentialsStore.warmUp(InceptionApiKey)
        return component.getForm()
    }

    override fun isModified(): Boolean {
        return component.getApiKey() != CredentialsStore.getCachedCredential(InceptionApiKey)
    }

    override fun apply() {
        CredentialsStore.setCredential(InceptionApiKey, component.getApiKey())
        ModelReplacementDialog.showDialogIfNeeded(ServiceType.INCEPTION)
    }

    override fun reset() {
        component.setApiKey(CredentialsStore.getCachedCredential(InceptionApiKey))
        component.loadApiKey()
    }

    override fun disposeUIResources() {
        component.dispose()
    }
}
