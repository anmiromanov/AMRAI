package com.amrai.settings.service.codegpt

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.amrai.credentials.CredentialsStore.CredentialKey.CodeGptApiKey
import com.amrai.credentials.CredentialsStore.getCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.util.ApplicationUtil
import javax.swing.JComponent

class CodeGPTServiceConfigurable : Configurable {

    private lateinit var component: CodeGPTServiceForm
    private var uiComponent: JComponent? = null

    override fun getDisplayName(): String {
        return "AMRAI: AMRAI Service"
    }

    override fun createComponent(): JComponent {
        component = CodeGPTServiceForm()
        uiComponent = component.getForm()
        return uiComponent as JComponent
    }

    override fun isModified(): Boolean {
        return component.isModified() || component.getApiKey() != getCredential(CodeGptApiKey)
    }

    override fun apply() {
        setCredential(CodeGptApiKey, component.getApiKey())
        component.applyChanges()

        val modality = ModalityState.stateForComponent(uiComponent ?: component.getForm())
        ApplicationUtil.findCurrentProject()
            ?.service<CodeGPTService>()
            ?.syncUserDetailsAsync(component.getApiKey(), true, modality)
    }

    override fun reset() {
        component.resetForm()
    }
}
