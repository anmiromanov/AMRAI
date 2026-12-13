package com.amrai.settings.service.custom.form

import com.intellij.openapi.ui.MessageType
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.FormBuilder
import com.amrai.CodeGPTBundle
import com.amrai.completions.CancellableRequest
import com.amrai.completions.CompletionError
import com.amrai.completions.CompletionStreamEventListener
import com.amrai.completions.CompletionRequestService
import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceFormTabbedPane
import com.amrai.settings.service.custom.form.model.CustomServiceChatCompletionSettingsData
import com.amrai.ui.OverlayUtil
import com.amrai.ui.URLTextField
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel

class CustomServiceChatCompletionForm(
    state: CustomServiceChatCompletionSettingsData,
    val getApiKey: () -> String?
) {

    private val urlField = URLTextField(state.url, 30)
    private val promptCacheCheckBox = JBCheckBox(
        CodeGPTBundle.get("settingsConfigurable.service.custom.openai.promptCacheControl.label"),
        state.enablePromptCacheControl
    )
    private val tabbedPane = CustomServiceFormTabbedPane(state.headers, state.body)
    private val testConnectionButton = JButton(
        CodeGPTBundle.get("settingsConfigurable.service.custom.openai.testConnection.label")
    )

    init {
        testConnectionButton.addActionListener {
            testConnection()
        }
    }

    var url: String
        get() = urlField.text
        set(url) {
            urlField.text = url
        }

    var headers: MutableMap<String, String>
        get() = tabbedPane.headers
        set(value) {
            tabbedPane.headers = value
        }

    var body: MutableMap<String, Any>
        get() = tabbedPane.body
        set(value) {
            tabbedPane.body = value
        }

    var enablePromptCacheControl: Boolean
        get() = promptCacheCheckBox.isSelected
        set(enabled) {
            promptCacheCheckBox.isSelected = enabled
        }

    val form: JPanel
        get() = FormBuilder.createFormBuilder()
            .addVerticalGap(8)
            .addLabeledComponent(
                CodeGPTBundle.get("settingsConfigurable.service.custom.openai.url.label"),
                JPanel(BorderLayout(8, 0)).apply {
                    add(urlField, BorderLayout.CENTER)
                    add(testConnectionButton, BorderLayout.EAST)
                }
            )
            .addComponent(tabbedPane)
            .addVerticalGap(4)
            .addComponent(promptCacheCheckBox)
            .addComponentFillVertically(JPanel(), 0)
            .panel

    fun resetForm(settings: CustomServiceChatCompletionSettingsState) {
        urlField.text = settings.url
        tabbedPane.headers = settings.headers
        tabbedPane.body = settings.body
        promptCacheCheckBox.isSelected = settings.enablePromptCacheControl
    }

    private fun testConnection() {
        testConnectionButton.isEnabled = false
        testConnectionButton.text = "Testing..."

        val settings = CustomServiceChatCompletionSettingsState().apply {
            url = urlField.text
            headers.clear()
            headers.putAll(tabbedPane.headers)
            body.clear()
            body.putAll(tabbedPane.body)
        }

        val listener = TestConnectionEventListener()
        val request = CompletionRequestService.testCustomServiceConnectionAsync(
            settings = settings,
            apiKey = getApiKey.invoke(),
            modelId = settings.body["model"]?.toString(),
            eventListener = listener
        )
        listener.attachRequest(request)
    }

    internal inner class TestConnectionEventListener : CompletionStreamEventListener {
        private var responseReceived = false
        private var request: CancellableRequest? = null

        fun attachRequest(request: CancellableRequest) {
            this.request = request
        }

        override fun onMessage(message: String) {
            if (!responseReceived && message.isNotBlank()) {
                responseReceived = true
                testConnectionButton.isEnabled = true
                testConnectionButton.text =
                    CodeGPTBundle.get("settingsConfigurable.service.custom.openai.testConnection.label")
                OverlayUtil.showBalloon(
                    "Connection successful!",
                    MessageType.INFO,
                    testConnectionButton
                )
                request?.cancel()
            }
        }

        override fun onError(error: CompletionError, ex: Throwable) {
            testConnectionButton.isEnabled = true
            testConnectionButton.text =
                CodeGPTBundle.get("settingsConfigurable.service.custom.openai.testConnection.label")
            OverlayUtil.showBalloon(
                "Connection failed: ${error.message}",
                MessageType.ERROR,
                testConnectionButton
            )
        }

        override fun onComplete(messageBuilder: StringBuilder) {
            if (!responseReceived) {
                testConnectionButton.isEnabled = true
                testConnectionButton.text =
                    CodeGPTBundle.get("settingsConfigurable.service.custom.openai.testConnection.label")
                OverlayUtil.showBalloon(
                    "Connection successful!",
                    MessageType.INFO,
                    testConnectionButton
                )
            }
        }

        override fun onCancelled(messageBuilder: StringBuilder) {
            testConnectionButton.isEnabled = true
            testConnectionButton.text =
                CodeGPTBundle.get("settingsConfigurable.service.custom.openai.testConnection.label")
        }
    }
}
