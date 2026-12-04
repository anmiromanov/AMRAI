package com.amrai.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.amrai.codecompletions.CodeCompletionService
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType.*
import com.amrai.settings.service.codegpt.CodeGPTServiceSettings
import com.amrai.settings.service.custom.CustomServicesSettings
import com.amrai.settings.service.deepseek.DeepSeekSettings
import com.amrai.settings.service.llama.LlamaSettings
import com.amrai.settings.service.ollama.OllamaSettings
import com.amrai.settings.service.openai.OpenAISettings
import com.amrai.settings.service.mistral.MistralSettings
import com.amrai.settings.service.inception.InceptionSettings

abstract class CodeCompletionFeatureToggleActions(
    private val enableFeatureAction: Boolean
) : DumbAwareAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val serviceType =
            service<ModelSettings>().getServiceForFeature(FeatureType.CODE_COMPLETION)
        when (serviceType) {
            PROXYAI -> {
                service<CodeGPTServiceSettings>().state.codeCompletionSettings.codeCompletionsEnabled =
                    enableFeatureAction
            }

            OPENAI -> {
                OpenAISettings.getCurrentState().isCodeCompletionsEnabled = enableFeatureAction
            }

            LLAMA_CPP -> {
                LlamaSettings.getCurrentState().isCodeCompletionsEnabled = enableFeatureAction
            }

            OLLAMA -> {
                service<OllamaSettings>().state.codeCompletionsEnabled = enableFeatureAction
            }

            CUSTOM_OPENAI -> {
                service<CustomServicesSettings>()
                    .customServiceStateForFeatureType(FeatureType.CODE_COMPLETION)
                    .codeCompletionSettings.codeCompletionsEnabled = enableFeatureAction
            }

            MISTRAL -> {
                MistralSettings.getCurrentState().isCodeCompletionsEnabled = enableFeatureAction
            }

            INCEPTION -> {
                service<InceptionSettings>().state.codeCompletionsEnabled = enableFeatureAction
            }

            DEEPSEEK -> {
                service<DeepSeekSettings>().state.codeCompletionsEnabled = enableFeatureAction
            }

            ANTHROPIC,
            GOOGLE -> {
            }
        }
    }

    override fun update(e: AnActionEvent) {
        val selectedService =
            service<ModelSettings>().getServiceForFeature(FeatureType.CODE_COMPLETION)
        val codeCompletionEnabled =
            service<CodeCompletionService>().isCodeCompletionsEnabled(selectedService) == true
        e.presentation.isVisible = codeCompletionEnabled != enableFeatureAction
        e.presentation.isEnabled = when (selectedService) {
            PROXYAI,
            OPENAI,
            CUSTOM_OPENAI,
            LLAMA_CPP,
            OLLAMA,
            MISTRAL,
            INCEPTION -> true

            DEEPSEEK -> true

            ANTHROPIC,
            GOOGLE -> false
        }
    }

    override fun getActionUpdateThread(): ActionUpdateThread {
        return ActionUpdateThread.BGT
    }
}

class EnableCompletionsAction : CodeCompletionFeatureToggleActions(true)

class DisableCompletionsAction : CodeCompletionFeatureToggleActions(false)
