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
                || isApiKeyModified()
    }

    fun applyChanges() {
        service<CodeGPTServiceSettings>().state.run {
            nextEditsEnabled = enableNextEditsEnabledCheckBox.isSelected
            codeCompletionSettings.codeCompletionsEnabled =
                codeCompletionsEnabledCheckBox.isSelected
        }
        // Do not write an empty value while the initial load is still in flight, otherwise the
        // stored key would be erased just because the user toggled a checkbox.
        if (!isApiKeyPendingLoad()) {
            setCredential(CodeGptApiKey, getApiKey())
        }

        ApplicationUtil.findCurrentProject()?.service<GrpcClientService>()?.refreshConnection()
    }

    fun resetForm() {
        service<CodeGPTServiceSettings>().state.run {
            enableNextEditsEnabledCheckBox.isSelected = nextEditsEnabled
            codeCompletionsEnabledCheckBox.isSelected =
                codeCompletionSettings.codeCompletionsEnabled
        }
        val cached = getCachedCredential(CodeGptApiKey)
        apiKeyField.text = cached
        if (cached == null) loadApiKey()
    }

    private fun isApiKeyModified(): Boolean {
        val current = getApiKey()
        val cached = getCachedCredential(CodeGptApiKey)
        return when {
            cached == null -> current != null
            current == null -> false
            else -> current != cached
        }
    }

    private fun isApiKeyPendingLoad(): Boolean =
        apiKeyField.password.isEmpty() && getCachedCredential(CodeGptApiKey) != null

    private fun loadApiKey() {
        coroutineScope.launch {
            val apiKey = loadCredential(CodeGptApiKey)
            // The user may have started typing while PasswordSafe was being read; don't clobber their input.
            runInEdt { if (apiKeyField.password.isEmpty()) apiKeyField.text = apiKey }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
