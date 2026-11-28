package com.amrai.settings.service.codegpt

import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.service
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBPasswordField
import com.intellij.util.ui.FormBuilder
import com.amrai.CodeGPTBundle
import com.amrai.codecompletions.edit.GrpcClientService
import com.amrai.credentials.CredentialsStore.CredentialKey.CodeGptApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
import com.amrai.credentials.CredentialsStore.loadCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.ui.UIUtil
import com.amrai.util.ApplicationUtil
import com.amrai.util.coroutines.DisposableCoroutineScope
import javax.swing.JPanel

class CodeGPTServiceForm {

    private val apiKeyField = JBPasswordField().apply {
        columns = 30
    }

    private val coroutineScope = DisposableCoroutineScope()

    private val enableNextEditsEnabledCheckBox = JBCheckBox(
        CodeGPTBundle.get("codeCompletionsForm.enableNextEditText"),
        service<CodeGPTServiceSettings>().state.nextEditsEnabled
    )

    private val codeCompletionsEnabledCheckBox = JBCheckBox(
        CodeGPTBundle.get("codeCompletionsForm.enableFeatureText"),
        service<CodeGPTServiceSettings>().state.codeCompletionSettings.codeCompletionsEnabled
    )

    init {
        loadApiKey()
    }

    fun getForm(): JPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent(
            CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"),
            apiKeyField
        )
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.codegpt.apiKey.comment")
        )
        .addVerticalGap(4)
        .addComponent(codeCompletionsEnabledCheckBox)
        .addComponent(
            UIUtil.createComment(
                "settingsConfigurable.service.codegpt.enableCodeCompletion.comment",
                90
            )
        )
        .addVerticalGap(4)
        .addComponent(enableNextEditsEnabledCheckBox)
        .addComponent(
            UIUtil.createComment("settingsConfigurable.service.codegpt.enableNextEdits.comment", 90)
        )
        .addComponentFillVertically(JPanel(), 0)
        .panel

    fun getApiKey() = String(apiKeyField.password).ifEmpty { null }

    fun isModified() = service<CodeGPTServiceSettings>().state.run {
        enableNextEditsEnabledCheckBox.isSelected != nextEditsEnabled
                || codeCompletionsEnabledCheckBox.isSelected != codeCompletionSettings.codeCompletionsEnabled
                || getApiKey() != getCachedCredential(CodeGptApiKey)
    }

    fun applyChanges() {
        service<CodeGPTServiceSettings>().state.run {
            nextEditsEnabled = enableNextEditsEnabledCheckBox.isSelected
            codeCompletionSettings.codeCompletionsEnabled =
                codeCompletionsEnabledCheckBox.isSelected
        }
        setCredential(CodeGptApiKey, getApiKey())

        ApplicationUtil.findCurrentProject()?.service<GrpcClientService>()?.refreshConnection()
    }

    fun resetForm() {
        service<CodeGPTServiceSettings>().state.run {
            enableNextEditsEnabledCheckBox.isSelected = nextEditsEnabled
            codeCompletionsEnabledCheckBox.isSelected =
                codeCompletionSettings.codeCompletionsEnabled
        }
        apiKeyField.text = getCachedCredential(CodeGptApiKey)
    }

    private fun loadApiKey() {
        coroutineScope.launch {
            val apiKey = loadCredential(CodeGptApiKey)
            runInEdt { apiKeyField.text = apiKey }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
