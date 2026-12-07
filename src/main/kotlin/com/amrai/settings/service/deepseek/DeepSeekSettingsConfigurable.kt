package com.amrai.settings.service.deepseek

import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.settings.service.ModelReplacementDialog
import com.amrai.settings.service.ServiceType
import javax.swing.JComponent

class DeepSeekSettingsConfigurable : Configurable {

    private lateinit var component: DeepSeekSettingsForm

    override fun getDisplayName(): String {
        return "AMRAI: DeepSeek Service"
    }

    override fun createComponent(): JComponent {
        component = DeepSeekSettingsForm()
        CredentialsStore.warmUp(DeepSeekApiKey)
        return component.getForm()
    }

    override fun isModified(): Boolean {
        return component.isModified()
    }

    override fun apply() {
        component.applyChanges()

        ModelReplacementDialog.showDialogIfNeeded(ServiceType.DEEPSEEK)
    }

    override fun reset() {
        component.resetForm()
    }

    override fun disposeUIResources() {
        component.dispose()
    }
}
