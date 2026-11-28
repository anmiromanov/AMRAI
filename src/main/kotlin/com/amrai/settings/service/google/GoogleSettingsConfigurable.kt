package com.amrai.settings.service.google;

import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore.CredentialKey.GoogleApiKey
import com.amrai.credentials.CredentialsStore.getCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.service.ModelReplacementDialog
import com.amrai.settings.service.ServiceType
import javax.swing.JComponent

class GoogleSettingsConfigurable : Configurable {

    private lateinit var component: GoogleSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: Google Service"
    }

    override fun createComponent(): JComponent {
        component = GoogleSettingsForm()
        return component.getForm()
    }

    override fun isModified(): Boolean {
        return component.isModified() || component.getApiKey() != getCredential(GoogleApiKey)
    }

    override fun apply() {
        setCredential(GoogleApiKey, component.getApiKey())

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.GOOGLE)
    }

    override fun reset() {
        component.resetForm()
    }
}