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
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class InceptionSettingsForm {
    private val apiKeyField = JBPasswordField().apply { columns = 30 }
    private val coroutineScope = DisposableCoroutineScope()

    // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
    @Volatile
    private var apiKeyLoading = true
    // Whether the user has typed in the field; guards the async load from clobbering their edit.
    private var apiKeyEdited = false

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
        apiKeyEdited = false
        apiKeyField.text = value ?: ""
    }

    /** True while the initial PasswordSafe read is still in flight. */
    fun isApiKeyLoading(): Boolean = apiKeyLoading

    fun loadApiKey() {
        apiKeyLoading = true
        coroutineScope.launch {
            val apiKey = loadCredential(InceptionApiKey)
            runInEdt {
                apiKeyLoading = false
                // Only populate the field if the user hasn't touched it; an intentional clear must survive.
                if (!apiKeyEdited) setApiKey(apiKey)
            }
        }
    }

    fun dispose() = coroutineScope.dispose()
}
