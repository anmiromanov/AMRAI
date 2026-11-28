package com.amrai.settings.service.inception

import com.intellij.openapi.application.runInEdt
import com.intellij.ui.components.JBPasswordField
import com.intellij.util.ui.FormBuilder
import com.amrai.CodeGPTBundle
import com.amrai.credentials.CredentialsStore.CredentialKey.InceptionApiKey
import com.amrai.credentials.CredentialsStore.loadCredential
import com.amrai.ui.UIUtil
import com.amrai.util.coroutines.DisposableCoroutineScope
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

class InceptionSettingsForm {
    private val apiKeyField = JBPasswordField().apply { columns = 30 }
    private val coroutineScope = DisposableCoroutineScope()

    init {
        loadApiKey()
    }

    private val panel: JPanel = FormBuilder.createFormBuilder()
        .addLabeledComponent(CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"), apiKeyField)
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.inception.apiKey.comment") as JLabel
        )
        .addComponentFillVertically(JPanel(), 0)
        .panel

    fun getForm(): JComponent = panel

    fun getApiKey(): String? = String(apiKeyField.password).ifEmpty { null }

    fun setApiKey(value: String?) {
        apiKeyField.text = value ?: ""
    }

    fun loadApiKey() {
        coroutineScope.launch {
            val apiKey = loadCredential(InceptionApiKey)
            // The user may have started typing while PasswordSafe was being read; don't clobber their input.
            runInEdt { if (apiKeyField.password.isEmpty()) setApiKey(apiKey) }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
