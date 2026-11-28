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
        val cached = getCachedCredential(GoogleApiKey)
        apiKeyField.text = cached
        if (cached == null) loadApiKey()
    }

    fun isModified(): Boolean {
        val current = getApiKey()
        val cached = getCachedCredential(GoogleApiKey)
        return when {
            // Nothing stored yet: let the user enter a key, but don't lose it before the load completes.
            cached == null -> current != null
            // Stored key exists but the field is still empty: most likely the async load hasn't
            // finished yet, so treat the form as unchanged instead of overwriting the key on apply.
            current == null -> false
            else -> current != cached
        }
    }

    private fun loadApiKey() {
        coroutineScope.launch {
            val apiKey = loadCredential(GoogleApiKey)
            // The user may have started typing while PasswordSafe was being read; don't clobber their input.
            runInEdt { if (apiKeyField.password.isEmpty()) apiKeyField.text = apiKey }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
