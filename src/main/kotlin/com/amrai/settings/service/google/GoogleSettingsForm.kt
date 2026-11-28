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
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class GoogleSettingsForm {

    private val apiKeyField = JBPasswordField()
    private val coroutineScope = DisposableCoroutineScope()

    // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
    @Volatile
    private var apiKeyLoading = true
    // Whether the user has typed in the field; guards the async load from clobbering their edit.
    private var apiKeyEdited = false

    init {
        apiKeyField.columns = 30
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
            UIUtil.createComment("settingsConfigurable.service.google.apiKey.comment")
        )
        .addComponentFillVertically(JPanel(), 0)
        .panel

    fun getApiKey(): String? = String(apiKeyField.password).ifEmpty { null }

    fun resetForm() {
        apiKeyField.text = getCachedCredential(GoogleApiKey)
        if (apiKeyLoading) loadApiKey()
    }

    fun isModified(): Boolean {
        if (apiKeyLoading) return false
        val current = getApiKey()
        val cached = getCachedCredential(GoogleApiKey)
        return when {
            // Nothing stored yet: let the user enter a key.
            cached == null -> current != null
            // Stored key exists but the field is empty: the user intentionally cleared it.
            current == null -> true
            else -> current != cached
        }
    }

    private fun loadApiKey() {
        apiKeyLoading = true
        coroutineScope.launch {
            val apiKey = loadCredential(GoogleApiKey)
            runInEdt {
                // Only populate the field if the user hasn't touched it; an intentional clear must survive.
                if (!apiKeyEdited) apiKeyField.text = apiKey
                apiKeyLoading = false
            }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
