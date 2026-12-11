package com.amrai.settings.models

import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.anthropic.AnthropicClientSettings
import ai.koog.prompt.executor.clients.anthropic.AnthropicLLMClient
import ai.koog.prompt.executor.clients.anthropic.AnthropicModels.Haiku_4_5
import ai.koog.prompt.executor.clients.anthropic.AnthropicModels.Opus_4_5
import ai.koog.prompt.executor.clients.anthropic.AnthropicModels.Sonnet_4_5
import ai.koog.prompt.executor.clients.google.GoogleClientSettings
import ai.koog.prompt.executor.clients.google.GoogleLLMClient
import com.intellij.openapi.components.service
import com.amrai.agent.cache.installAnthropicPromptCache
import com.amrai.agent.clients.*
import com.amrai.credentials.CredentialsStore.CredentialKey
import com.amrai.credentials.CredentialsStore.getCredential
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.CustomServiceSettingsState
import com.amrai.settings.service.custom.CustomServicesSettings
import com.amrai.settings.service.llama.LlamaSettings
import com.amrai.settings.service.ollama.OllamaSettings
import com.amrai.settings.service.openai.OpenAISettings

object LLMClientFactory {

    private val supportedServices = setOf(
        ServiceType.PROXYAI,
        ServiceType.OPENAI,
        ServiceType.ANTHROPIC,
        ServiceType.GOOGLE,
        ServiceType.DEEPSEEK,
        ServiceType.MISTRAL,
        ServiceType.LLAMA_CPP,
        ServiceType.OLLAMA,
        ServiceType.CUSTOM_OPENAI,
        ServiceType.INCEPTION,
    )

    fun supportedServiceTypes(): Set<ServiceType> = supportedServices

    fun createClient(
        serviceType: ServiceType,
        featureType: FeatureType,
        customServiceId: String? = null,
    ): LLMClient {
        return when (serviceType) {
            ServiceType.PROXYAI -> {
                val apiKey = getCredential(CredentialKey.CodeGptApiKey) ?: ""
                val baseUrl = System.getProperty("proxyai.baseUrl")
                    ?: ProxyAIClientSettings.DEFAULT_BASE_URL
                ProxyAILLMClient(
                    apiKey = apiKey,
                    settings = ProxyAIClientSettings(baseUrl = baseUrl),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.OPENAI -> {
                val apiKey = getCredential(CredentialKey.OpenaiApiKey) ?: ""
                val baseUrl = System.getProperty("openai.baseUrl") ?: "https://api.openai.com"
                CodeGPTOpenAILLMClient(
                    apiKey = apiKey,
                    organization = OpenAISettings.getCurrentState().organization,
                    baseUrl = baseUrl,
                    model = resolveOpenAICodeCompletionModel(),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.ANTHROPIC -> {
                val apiKey = getCredential(CredentialKey.AnthropicApiKey) ?: ""
                val baseUrl = System.getProperty("anthropic.baseUrl")
                    ?: "https://api.anthropic.com"
                val modelVersionsMap = mapOf(
                    Opus_4_6 to "claude-opus-4-6",
                    Opus_4_5 to "claude-opus-4-5-20251101",
                    Sonnet_4_6 to "claude-sonnet-4-6",
                    Sonnet_4_5 to "claude-sonnet-4-5-20250929",
                    Haiku_4_5 to "claude-haiku-4-5-20251001",
                )

                AnthropicLLMClient(
                    apiKey = apiKey,
                    baseClient = HttpClientProvider.createHttpClient().installAnthropicPromptCache(),
                    settings = AnthropicClientSettings(
                        modelVersionsMap = modelVersionsMap,
                        baseUrl = baseUrl
                    )
                )
            }

            ServiceType.GOOGLE -> {
                val apiKey = getCredential(CredentialKey.GoogleApiKey) ?: ""
                val baseUrl =
                    System.getProperty("google.baseUrl")
                        ?: "https://generativelanguage.googleapis.com"
                GoogleLLMClient(
                    apiKey = apiKey,
                    settings = GoogleClientSettings(baseUrl = baseUrl),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.DEEPSEEK -> {
                val apiKey = getCredential(CredentialKey.DeepSeekApiKey) ?: ""
                val baseUrl = System.getProperty("deepseek.baseUrl")
                    ?: CodeGPTDeepSeekLLMClient.DEFAULT_BASE_URL
                CodeGPTDeepSeekLLMClient(
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = resolveDeepSeekCodeCompletionModel(),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.MISTRAL -> {
                val apiKey = getCredential(CredentialKey.MistralApiKey) ?: ""
                val baseUrl = System.getProperty("mistral.baseUrl")
                    ?: "https://api.mistral.ai"
                CodeGPTMistralAILLMClient(
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = currentCodeCompletionModel(),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.INCEPTION -> {
                val apiKey = getCredential(CredentialKey.InceptionApiKey) ?: ""
                InceptionAILLMClient(apiKey, baseClient = HttpClientProvider.createHttpClient())
            }

            ServiceType.LLAMA_CPP -> {
                val settings = service<LlamaSettings>().state
                LlamaCppLLMClient(
                    baseUrl = System.getProperty("llama.baseUrl")
                        ?: settings.serverPort?.let { "http://localhost:$it" }
                        ?: "http://localhost:8080",
                    state = settings,
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.OLLAMA -> {
                val settings = service<OllamaSettings>().state
                val baseUrl = service<OllamaSettings>().state.host
                    ?: System.getProperty("ollama.baseUrl")
                    ?: "http://localhost:11434"
                CodeGPTOllamaClient(
                    settings = settings,
                    baseUrl = baseUrl,
                    apiKey = getCredential(CredentialKey.OllamaApikey),
                    baseClient = HttpClientProvider.createHttpClient()
                )
            }

            ServiceType.CUSTOM_OPENAI -> {
                val state = resolveCustomServiceState(featureType, customServiceId)
                val serviceId = state.id ?: error("No custom service configured")
                val apiKey = getCredential(CredentialKey.CustomServiceApiKeyById(serviceId))
                    ?: ""

                when (featureType) {
                    FeatureType.CODE_COMPLETION -> CustomOpenAILLMClient.fromCodeCompletionSettingsState(
                        apiKey,
                        state.codeCompletionSettings,
                        HttpClientProvider.createHttpClient()
                    )

                    else -> CustomOpenAILLMClient.fromSettingsState(
                        apiKey,
                        state.chatCompletionSettings,
                        HttpClientProvider.createHttpClient()
                    )
                }
            }
        }
    }

    /**
     * Resolves the custom OpenAI profile to use. An explicit [customServiceId] (for example one
     * pinned on a subagent) always wins over the profile selected for the feature.
     */
    internal fun resolveCustomServiceState(
        featureType: FeatureType,
        customServiceId: String? = null,
        settings: CustomServicesSettings = service(),
    ): CustomServiceSettingsState {
        return settings.findServiceState(customServiceId)
            ?: settings.customServiceStateForFeatureType(featureType)
    }

    private fun currentCodeCompletionModel(): String {
        return service<ModelSettings>().getModelSelectionForFeature(FeatureType.CODE_COMPLETION).modelId
    }

    /**
     * Resolves the FIM model for DeepSeek. When the CODE_COMPLETION selection belongs to another
     * provider, fall back to the DeepSeek default instead of forwarding a foreign model id to the
     * FIM endpoint.
     */
    private fun resolveDeepSeekCodeCompletionModel(): String {
        val selection = service<ModelSettings>().getModelSelectionForFeature(FeatureType.CODE_COMPLETION)
        return if (selection.provider == ServiceType.DEEPSEEK) {
            selection.modelId
        } else {
            CodeGPTDeepSeekLLMClient.DEFAULT_CODE_COMPLETION_MODEL
        }
    }

    private fun resolveOpenAICodeCompletionModel(): String {
        val current =
            service<ModelSettings>().getModelSelectionForFeature(FeatureType.CODE_COMPLETION)
        return if (current.modelId == ModelCatalog.GPT_3_5_TURBO_INSTRUCT) {
            current.modelId
        } else {
            ModelCatalog.GPT_3_5_TURBO_INSTRUCT
        }
    }
}
