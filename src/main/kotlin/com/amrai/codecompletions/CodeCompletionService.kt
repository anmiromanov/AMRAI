package com.amrai.codecompletions

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.amrai.agent.clients.CodeCompletionCapable
import com.amrai.agent.clients.CustomOpenAILLMClient
import com.amrai.agent.clients.toCompletionError
import com.amrai.codecompletions.edit.GrpcClientService
import com.amrai.completions.CancellableRequest
import com.amrai.completions.CompletionStreamEventListener
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.models.LLMClientFactory
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.ServiceType.*
import com.amrai.settings.service.codegpt.CodeGPTServiceSettings
import com.amrai.settings.service.custom.CustomServiceCodeCompletionSettingsState
import com.amrai.settings.service.custom.CustomServicesSettings
import com.amrai.settings.service.deepseek.DeepSeekSettings
import com.amrai.settings.service.inception.InceptionSettings
import com.amrai.settings.service.llama.LlamaSettings
import com.amrai.settings.service.mistral.MistralSettings
import com.amrai.settings.service.ollama.OllamaSettings
import com.amrai.settings.service.openai.OpenAISettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Service
class CodeCompletionService {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun getSelectedModelCode(): String {
        return ModelSettings.getInstance().getModelForFeature(FeatureType.CODE_COMPLETION)
    }

    fun isCodeCompletionsEnabled(): Boolean = isCodeCompletionsEnabled(
        ModelSettings.getInstance().getServiceForFeature(FeatureType.CODE_COMPLETION)
    )

    fun isCodeCompletionsEnabled(selectedService: ServiceType): Boolean =
        when (selectedService) {
            PROXYAI -> service<CodeGPTServiceSettings>().state.codeCompletionSettings.codeCompletionsEnabled
            OPENAI -> OpenAISettings.getCurrentState().isCodeCompletionsEnabled
            CUSTOM_OPENAI -> service<CustomServicesSettings>()
                .customServiceStateForFeatureType(FeatureType.CODE_COMPLETION)
                .codeCompletionSettings
                .codeCompletionsEnabled

            MISTRAL -> MistralSettings.getCurrentState().isCodeCompletionsEnabled
            LLAMA_CPP -> LlamaSettings.isCodeCompletionsPossible()
            OLLAMA -> service<OllamaSettings>().state.codeCompletionsEnabled
            INCEPTION -> service<InceptionSettings>().state.codeCompletionsEnabled
            DEEPSEEK -> service<DeepSeekSettings>().state.codeCompletionsEnabled
            else -> false
        }

    fun getCodeCompletionAsync(
        infillRequest: InfillRequest,
        eventListener: CompletionStreamEventListener
    ): CancellableRequest {
        val selectedService = ModelSettings.getInstance().getServiceForFeature(FeatureType.CODE_COMPLETION)
        return when (selectedService) {
            OPENAI, CUSTOM_OPENAI, MISTRAL, OLLAMA, LLAMA_CPP, INCEPTION, DEEPSEEK ->
                executeCodeCompletion(selectedService, infillRequest, eventListener)

            PROXYAI -> executeProxyAICodeCompletion(infillRequest, eventListener)
            ANTHROPIC, GOOGLE -> throw IllegalArgumentException("Code completion not supported for $selectedService")
        }
    }

    fun testCustomOpenAIConnectionAsync(
        settings: CustomServiceCodeCompletionSettingsState,
        apiKey: String?,
        eventListener: CompletionStreamEventListener
    ): CancellableRequest {
        return executeWithClient(
            clientProvider = {
                CustomOpenAILLMClient.fromCodeCompletionSettingsState(
                    apiKey.orEmpty(),
                    settings
                )
            },
            infillRequest = InfillRequest.Builder("Hello", "!", 0).build(),
            eventListener = eventListener
        )
    }

    private fun executeCodeCompletion(
        serviceType: ServiceType,
        infillRequest: InfillRequest,
        eventListener: CompletionStreamEventListener
    ): CancellableRequest {
        return executeWithClient(
            clientProvider = {
                val client = LLMClientFactory.createClient(serviceType, FeatureType.CODE_COMPLETION)
                client as? CodeCompletionCapable
                    ?: error("Code completion not supported by ${client::class.simpleName}")
            },
            infillRequest = infillRequest,
            eventListener = eventListener
        )
    }

    private fun executeProxyAICodeCompletion(
        infillRequest: InfillRequest,
        eventListener: CompletionStreamEventListener
    ): CancellableRequest {
        val project = infillRequest.editor?.project
            ?: throw IllegalArgumentException("AMRAI code completion requires an active editor project")
        return project.service<GrpcClientService>()
            .getCodeCompletionAsync(infillRequest, eventListener)
    }

    private fun executeWithClient(
        clientProvider: () -> CodeCompletionCapable,
        infillRequest: InfillRequest,
        eventListener: CompletionStreamEventListener
    ): CancellableRequest {
        val job = scope.launch {
            val messageBuilder = StringBuilder()
            val client = clientProvider()
            try {
                val completion = client.getCodeCompletion(infillRequest)
                eventListener.onOpen()
                if (completion.isNotEmpty()) {
                    messageBuilder.append(completion)
                    eventListener.onMessage(completion)
                }
                eventListener.onComplete(messageBuilder)
            } catch (_: CancellationException) {
                eventListener.onCancelled(messageBuilder)
            } catch (ex: Throwable) {
                eventListener.onError(ex.toCompletionError(), ex)
            } finally {
                runCatching { client.close() }
            }
        }

        return CancellableRequest { job.cancel() }
    }
}
