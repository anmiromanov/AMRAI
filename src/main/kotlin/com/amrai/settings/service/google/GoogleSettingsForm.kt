package com.amrai.settings.service.google

import com.intellij.openapi.application.runInEdt
import com.intellij.ui.components.JBPasswordField
import com.intellij.util.ui.FormBuilder
import com.amrai.CodeGPTBundle
import com.amrai.credentials.CredentialsStore.CredentialKey.GoogleApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
import com.amrai.credentials.CredentialsStore.loadCredential
import com.amrai.ui.UIUtil
import com.amrai.util.coroutines.DisposableCoroutineScope
import javax.swing.JPanel

class GoogleSettingsForm {

    private val apiKeyField = JBPasswordField()
    private val coroutineScope = DisposableCoroutineScope()

    init {
        apiKeyField.columns = 30
        loadApiKey()
    }

    fun getForm(): JPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent(
            CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"),
            apiKeyField
        )
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.google.apiKey.comment")
        )
        .addComponentFillVertically(JPanel(), 0)
        .panel

    fun getApiKey(): String? = String(apiKeyField.password).ifEmpty { null }

    fun resetForm() {
        apiKeyField.text = getCachedCredential(GoogleApiKey)
    }

    fun isModified(): Boolean = getApiKey() != getCachedCredential(GoogleApiKey)

    private fun loadApiKey() {
        coroutineScope.launch {
            val apiKey = loadCredential(GoogleApiKey)
            runInEdt { apiKeyField.text = apiKey }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
