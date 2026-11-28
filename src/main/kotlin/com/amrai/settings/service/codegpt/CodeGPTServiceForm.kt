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
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class CodeGPTServiceForm {

    private val apiKeyField = JBPasswordField().apply {
        columns = 30
    }

    private val coroutineScope = DisposableCoroutineScope()

    // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
    @Volatile
    private var apiKeyLoading = true
    // Whether the user has typed in the field; guards the async load from clobbering their edit.
    private var apiKeyEdited = false

    private val enableNextEditsEnabledCheckBox = JBCheckBox(
        CodeGPTBundle.get("codeCompletionsForm.enableNextEditText"),
        service<CodeGPTServiceSettings>().state.nextEditsEnabled
    )

    private val codeCompletionsEnabledCheckBox = JBCheckBox(
        CodeGPTBundle.get("codeCompletionsForm.enableFeatureText"),
        service<CodeGPTServiceSettings>().state.codeCompletionSettings.codeCompletionsEnabled
    )

    init {
        apiKeyField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) {
                apiKeyEdited = true
            }

            override fun removeUpdate(e: DocumentEvent) {
                apiKeyEdited = true
            }

            override fun changedUpdate(e: DocumentEvent) {}
        })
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
        apiKeyField.text = getCachedCredential(CodeGptApiKey)
        if (apiKeyLoading) loadApiKey()
    }

    private fun isApiKeyModified(): Boolean {
        if (apiKeyLoading) return false
        val current = getApiKey()
        val cached = getCachedCredential(CodeGptApiKey)
        return when {
            cached == null -> current != null
            current == null -> true
            else -> current != cached
        }
    }

    private fun isApiKeyPendingLoad(): Boolean = apiKeyLoading

    private fun loadApiKey() {
        apiKeyLoading = true
        coroutineScope.launch {
            val apiKey = loadCredential(CodeGptApiKey)
            runInEdt {
                // Only populate the field if the user hasn't touched it; an intentional clear must survive.
                if (!apiKeyEdited) apiKeyField.text = apiKey
                apiKeyLoading = false
            }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
