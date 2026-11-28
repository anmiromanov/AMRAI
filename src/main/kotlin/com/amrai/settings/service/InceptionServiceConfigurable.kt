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
        return component.getForm()
    }

    override fun isModified(): Boolean {
        if (component.isApiKeyLoading()) return false
        val current = component.getApiKey()
        val cached = CredentialsStore.getCachedCredential(InceptionApiKey)
        return when {
            cached == null -> current != null
            current == null -> true
            else -> current != cached
        }
    }

    override fun apply() {
        // Do not write an empty value while the initial load is still in flight.
        if (!component.isApiKeyLoading()) {
            CredentialsStore.setCredential(InceptionApiKey, component.getApiKey())
        }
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
