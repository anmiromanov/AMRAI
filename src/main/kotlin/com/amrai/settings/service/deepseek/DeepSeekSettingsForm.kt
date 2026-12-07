package com.amrai.settings.service.deepseek

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.ui.TitledSeparator
import com.intellij.ui.components.JBPasswordField
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.ui.FormBuilder
import com.amrai.CodeGPTBundle
import com.amrai.agent.clients.CodeGPTDeepSeekLLMClient
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.credentials.CredentialsStore.getCachedCredential
import com.amrai.credentials.CredentialsStore.loadCredential
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.service.CodeCompletionConfigurationForm
import com.amrai.ui.OverlayUtil
import com.amrai.ui.UIUtil
import com.amrai.util.coroutines.DisposableCoroutineScope
import com.intellij.notification.NotificationType
import kotlinx.coroutines.runBlocking
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class DeepSeekSettingsForm {

    private val apiKeyField = JBPasswordField()
    private val refreshModelsButton =
        JButton(CodeGPTBundle.get("settingsConfigurable.service.deepseek.models.refresh"))
    private val codeCompletionConfigurationForm = CodeCompletionConfigurationForm(
        service<DeepSeekSettings>().state.codeCompletionsEnabled,
        fimOverride = null,
        fimTemplate = null,
    )
    private val coroutineScope = DisposableCoroutineScope()

    // True while PasswordSafe is being read, so callers don't treat an empty field as a deliberate clear.
    @Volatile
    private var apiKeyLoading = true
    // Whether the user has typed in the field; guards the async load from clobbering their edit.
    private var apiKeyEdited = false

    companion object {
        private val logger = thisLogger()
    }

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
        refreshModelsButton.addActionListener { refreshModels() }
        loadApiKey()
    }

    fun getForm(): JPanel = FormBuilder.createFormBuilder()
        .addComponent(TitledSeparator(CodeGPTBundle.get("settingsConfigurable.shared.authentication.title")))
        .addLabeledComponent(
            CodeGPTBundle.get("settingsConfigurable.shared.apiKey.label"),
            apiKeyField
        )
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.deepseek.apiKey.comment")
        )
        .addVerticalGap(8)
        .addComponent(refreshModelsButton)
        .addComponentToRightColumn(
            UIUtil.createComment("settingsConfigurable.service.deepseek.models.refresh.comment")
        )
        .addComponent(TitledSeparator(CodeGPTBundle.get("shared.codeCompletions")))
        .addComponent(UIUtil.withEmptyLeftBorder(codeCompletionConfigurationForm.getForm()))
        .addComponentFillVertically(JPanel(), 0)
        .panel

    fun getApiKey(): String? = String(apiKeyField.password).ifEmpty { null }

    fun resetForm() {
        codeCompletionConfigurationForm.isCodeCompletionsEnabled =
            service<DeepSeekSettings>().state.codeCompletionsEnabled
        apiKeyField.text = getCachedCredential(DeepSeekApiKey)
        if (apiKeyLoading) loadApiKey()
    }

    fun applyChanges() {
        service<DeepSeekSettings>().state.codeCompletionsEnabled =
            codeCompletionConfigurationForm.isCodeCompletionsEnabled
        // Do not write an empty value while the initial load is still in flight.
        if (!apiKeyLoading) {
            setCredential(DeepSeekApiKey, getApiKey())
        }
    }

    fun isModified(): Boolean {
        val codeCompletionsChanged =
            codeCompletionConfigurationForm.isCodeCompletionsEnabled !=
                service<DeepSeekSettings>().state.codeCompletionsEnabled
        return codeCompletionsChanged || isApiKeyModified()
    }

    private fun isApiKeyModified(): Boolean {
        if (apiKeyLoading) return false
        val current = getApiKey()
        val cached = getCachedCredential(DeepSeekApiKey)
        return when {
            cached == null -> current != null
            current == null -> true
            else -> current != cached
        }
    }

    private fun loadApiKey() {
        apiKeyLoading = true
        coroutineScope.launch {
            val apiKey = loadCredential(DeepSeekApiKey)
            runInEdt {
                // Only populate the field if the user hasn't touched it; an intentional clear must survive.
                if (!apiKeyEdited) apiKeyField.text = apiKey
                apiKeyLoading = false
            }
        }
    }

    private fun refreshModels() {
        val apiKey = getApiKey() ?: getCachedCredential(DeepSeekApiKey)
        val baseUrl = System.getProperty("deepseek.baseUrl")
            ?: CodeGPTDeepSeekLLMClient.DEFAULT_BASE_URL
        refreshModelsButton.isEnabled = false

        ReadAction.nonBlocking<List<String>> {
            runCatching { runBlocking { fetchDeepSeekModels(baseUrl, apiKey) } }
                .onSuccess { mergeAvailableModels(it) }
                .getOrElse {
                    logger.warn("Failed to load DeepSeek models", it)
                    emptyList()
                }
        }
            .finishOnUiThread(ModalityState.defaultModalityState()) { models ->
                refreshModelsButton.isEnabled = true
                if (models.isEmpty()) {
                    OverlayUtil.showNotification(
                        "Unable to load DeepSeek models",
                        NotificationType.ERROR
                    )
                }
            }
            .submit(AppExecutorUtil.getAppExecutorService())
    }

    private suspend fun fetchDeepSeekModels(baseUrl: String, apiKey: String?): List<String> {
        val client = CodeGPTDeepSeekLLMClient(
            apiKey = apiKey.orEmpty(),
            baseUrl = baseUrl,
        )
        return try {
            client.models().map { it.id }.sorted()
        } finally {
            runCatching { client.close() }
        }
    }

    private fun mergeAvailableModels(models: List<String>) {
        val availableModels = service<DeepSeekSettings>().state.availableModels
        availableModels.removeAll { it !in models }
        models.forEach { model ->
            if (model !in availableModels) {
                availableModels.add(model)
            }
        }
        availableModels.sort()
    }

    fun dispose() = coroutineScope.dispose()
}
