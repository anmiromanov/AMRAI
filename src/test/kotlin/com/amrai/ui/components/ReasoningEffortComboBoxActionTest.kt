package com.amrai.ui.components

import com.intellij.openapi.components.service
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class ReasoningEffortComboBoxActionTest : IntegrationTest() {

    fun testControlIsGatedBySelectedModel() {
        val modelSettings = service<ModelSettings>()
        val previous = modelSettings.getModelSelectionForFeature(FeatureType.CHAT)
        try {
            modelSettings.setModelWithProvider(FeatureType.CHAT, "gpt-4.1", ServiceType.OPENAI)
            val action = ReasoningEffortComboBoxAction(FeatureType.CHAT, testRootDisposable)
            val button = action.createCustomComponent()
            assertThat(button.isEnabled).isFalse()

            modelSettings.setModelWithProvider(FeatureType.CHAT, "gpt-5.4", ServiceType.OPENAI)
            refresh(button)
            assertThat(button.isEnabled).isTrue()

            modelSettings.setModelWithProvider(
                FeatureType.CHAT,
                "deepseek-v4-pro",
                ServiceType.DEEPSEEK
            )
            refresh(button)
            assertThat(button.isEnabled).isTrue()
        } finally {
            modelSettings.setModelWithProvider(FeatureType.CHAT, previous.model, previous.provider)
        }
    }

    private fun refresh(button: javax.swing.JComponent) {
        (button.getClientProperty("proxyai.refreshPresentation") as Runnable).run()
    }
}
