package com.amrai.agent.clients

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.post
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.clients.ConnectionTimeoutConfig
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIResponsesParams
import ai.koog.prompt.executor.clients.openai.base.models.*
import ai.koog.prompt.executor.clients.openai.models.OpenAIChatCompletionResponse
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.buildStreamFrameFlow
import ai.koog.prompt.streaming.requireEndFrame
import com.amrai.agent.agentJson
import com.amrai.agent.cache.OpenAICacheControlInjector
import com.amrai.agent.cache.PromptCacheSettings
import com.amrai.agent.cache.PromptCacheUsage
import com.amrai.agent.cache.withCacheUsage
import com.amrai.codecompletions.InfillPromptTemplate
import com.amrai.codecompletions.InfillRequest
import com.amrai.settings.Placeholder
import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceCodeCompletionSettingsState
import com.amrai.settings.service.custom.CustomServicePlaceholders
import com.amrai.util.JsonMapper
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.intellij.openapi.diagnostic.Logger
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.api.*
import io.ktor.client.plugins.sse.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.*
import kotlinx.serialization.json.JsonTransformingSerializer
import org.apache.commons.text.StringEscapeUtils
import java.net.URI
import java.util.UUID
import kotlin.time.Clock

/**
 * Implementation of [LLMClient] for OpenAI-compatible custom providers.
 *
 * Chat-completions requests keep the custom body/placeholder behavior.
 * Responses requests follow Koog's [OpenAILLMClient] path and only add custom params.
 */
class CustomOpenAILLMClient(
    private val apiKey: String,
    settings: OpenAIClientSettings,
    private val chatState: CustomServiceChatCompletionSettingsState? = null,
    private val codeCompletionState: CustomServiceCodeCompletionSettingsState? = null,
    private val baseClient: HttpClient = HttpClient(),
    clock: Clock = Clock.System
) : OpenAILLMClient(
    apiKey = apiKey,
    settings = settings,
    baseClient = baseClient,
    clock = clock,
), CodeCompletionCapable {

    data object CustomOpenAI : LLMProvider("custom-openai", "Custom OpenAI")

    private val chatCompletionsPath: String = settings.chatCompletionsPath

    companion object {
        private val logger = Logger.getInstance(CustomOpenAILLMClient::class.java)

        fun fromSettingsState(
            apiKey: String,
            state: CustomServiceChatCompletionSettingsState,
            baseClient: HttpClient = HttpClient(),
            timeoutConfig: ConnectionTimeoutConfig = ConnectionTimeoutConfig()
        ): CustomOpenAILLMClient {
            val settings = createClientSettings(
                url = state.url,
                timeoutConfig = timeoutConfig
            )
            val clientWithCustomHeaders = baseClient.config {
                install(FlattenCustomOpenAIAdditionalPropertiesPlugin)
                defaultRequest {
                    state.headers.forEach { (key, value) ->
                        val normalizedKey = key.trim()
                        if (normalizedKey.isEmpty()
                            || normalizedKey.equals("Authorization", ignoreCase = true)
                        ) {
                            return@forEach
                        }

                        header(
                            normalizedKey,
                            value.replace(CUSTOM_SERVICE_API_KEY_PLACEHOLDER, apiKey)
                        )
                    }
                }
            }
            // Installed as client configuration (not as a one-off HttpSend interceptor) so the
            // plugin survives the `baseClient.config { ... }` call made by Koog's client.
            return CustomOpenAILLMClient(
                apiKey = apiKey,
                settings = settings,
                chatState = state,
                baseClient = with(HttpClientProvider) {
                    clientWithCustomHeaders.installFailedResponseBodySaving()
                }
            )
        }

        fun fromCodeCompletionSettingsState(
            apiKey: String,
            state: CustomServiceCodeCompletionSettingsState,
            baseClient: HttpClient = HttpClient(),
            timeoutConfig: ConnectionTimeoutConfig = ConnectionTimeoutConfig()
        ): CustomOpenAILLMClient {
            return CustomOpenAILLMClient(
                apiKey = apiKey,
                settings = createClientSettings(
                    url = state.url,
                    timeoutConfig = timeoutConfig
                ),
                codeCompletionState = state,
                baseClient = baseClient
            )
        }

        private fun createClientSettings(
            url: String?,
            timeoutConfig: ConnectionTimeoutConfig
        ): OpenAIClientSettings {
            val uri = URI.create(url.orEmpty())
            val authority = uri.authority ?: uri.host
            val path = buildString {
                append(uri.path)
                uri.query?.takeIf { it.isNotBlank() }?.let { append("?").append(it) }
            }
            return OpenAIClientSettings(
                baseUrl = "${uri.scheme}://${authority}",
                chatCompletionsPath = path,
                responsesAPIPath = path,
                timeoutConfig = timeoutConfig
            )
        }
    }

    override fun llmProvider(): LLMProvider = CustomOpenAI

    private fun LLModel.hasResponsesEndpointCapability(): Boolean =
        this.capabilities?.any { it == LLMCapability.OpenAIEndpoint.Responses } == true

    private fun requireChatState(): CustomServiceChatCompletionSettingsState {
        return requireNotNull(chatState) {
            "Custom OpenAI chat request requested on a code-completion-only client"
        }
    }

    private fun requireCodeCompletionState(): CustomServiceCodeCompletionSettingsState {
        return requireNotNull(codeCompletionState) {
            "Custom OpenAI code completion requested on a chat-only client"
        }
    }

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): List<Message.Response> {
        val state = requireChatState()
        val finalPrompt = prompt.prepareForModel(model, state)
        return try {
            super.execute(finalPrompt, model, tools).withStableToolCallIds()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val errorDetails = extractDetailedErrorMessage(e)
            Companion.logger.error("Custom OpenAI execute failed: $errorDetails")
            throw LLMClientException(
                clientName = clientName,
                message = errorDetails,
                cause = e
            )
        }
    }

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> {
        val state = requireChatState()
        val finalPrompt = prompt.prepareForModel(model, state)

        // Responses API keeps its own streaming path; only the OpenAI-compatible
        // Chat Completions SSE path is re-implemented below so that provider-specific
        // delta fields (e.g. DeepSeek `reasoning_content`) are not silently dropped.
        return if (model.hasResponsesEndpointCapability() || finalPrompt.params is OpenAIResponsesParams) {
            super.executeStreaming(finalPrompt, model, tools)
        } else {
            executeChatCompletionsStreaming(finalPrompt, model, tools)
        }
    }

    private fun executeChatCompletionsStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> {
        model.requireCapability(LLMCapability.Completion)

        // When the custom body disables streaming ("stream": false), the provider answers
        // with a single application/json payload instead of SSE. Request it as a regular
        // completion and replay it as frames so the JSON response is not fed into the SSE parser.
        if (!requireChatState().shouldStream()) {
            return executeChatCompletionAsFrames(prompt, model, tools)
        }

        val messages = convertPromptToMessages(prompt, model)
        val request = serializeProviderChatRequest(
            messages = messages,
            model = model,
            tools = tools.map { it.toOpenAIChatTool() },
            toolChoice = prompt.params.toolChoice?.toOpenAIToolChoice(),
            params = prompt.params,
            stream = true
        )

        return channelFlow {
            httpClient.sse(
                path = chatCompletionsPath,
                request = request,
                requestBodyType = String::class,
                dataFilter = { normalizeStreamingPayload(it) != null },
                decodeStreamingResponse = { data ->
                    decodeReasoningAwareStreamChunk(data, json) { message ->
                        Companion.logger.warn(message)
                    } ?: DroppableStreamChunk
                },
                processStreamingChunk = { chunk -> chunk.takeIf { it !== DroppableStreamChunk } }
            ).collect { send(it) }
        }
            .catch { e ->
                if (e is CancellationException) throw e
                val errorDetails = extractDetailedErrorMessage(e)
                Companion.logger.error(
                    "Custom OpenAI streaming request failed: ${e::class.qualifiedName}: $errorDetails. " +
                        "messages=${describeRequestMessages(request, json)}"
                )
                throw LLMClientException(
                    clientName = clientName,
                    message = errorDetails,
                    cause = e
                )
            }
            .let { processReasoningAwareStream(it) }
            .requireEndFrame()
    }

    private fun executeChatCompletionAsFrames(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> = flow {
        val messages = convertPromptToMessages(prompt, model)
        val llmTools = tools.takeIf { it.isNotEmpty() }?.map { it.toOpenAIChatTool() }
        val request = serializeProviderChatRequest(
            messages = messages,
            model = model,
            tools = llmTools,
            toolChoice = prompt.params.toolChoice?.toOpenAIToolChoice(),
            params = prompt.params,
            stream = false
        )

        val payload = httpClient.post<String, String>(
            path = chatCompletionsPath,
            request = request
        )
        val response = decodeResponse(payload)
        val choice = processProviderChatResponse(response).firstOrNull()
            ?: throw LLMClientException(clientName, "Empty choices in response")

        buildStreamFrameFlow {
            choice.forEach { message ->
                when (message) {
                    is Message.Reasoning -> message.content.takeIf { it.isNotEmpty() }?.let {
                        emitReasoningDelta(id = message.id, text = it)
                    }

                    is Message.Tool.Call -> emitToolCallDelta(
                        id = message.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        name = message.tool,
                        args = message.content
                    )

                    is Message.Assistant -> message.content.takeIf { it.isNotEmpty() }?.let {
                        emitTextDelta(it)
                    }
                }
            }
            emitEnd(
                finishReason = choice.filterIsInstance<Message.Assistant>().firstOrNull()?.finishReason
                    ?: response.choices.firstOrNull()?.finishReason,
                metaInfo = choice.firstOrNull()?.metaInfo
            )
        }.collect { emit(it) }
    }
        .catch { e ->
            if (e is CancellationException) throw e
            val errorDetails = extractDetailedErrorMessage(e)
            Companion.logger.error(
                "Custom OpenAI non-streaming chat request failed: ${e::class.qualifiedName}: $errorDetails"
            )
            throw LLMClientException(
                clientName = clientName,
                message = errorDetails,
                cause = e
            )
        }
        .requireEndFrame()

    private fun processReasoningAwareStream(
        response: Flow<ReasoningAwareStreamResponse>
    ): Flow<StreamFrame> = buildStreamFrameFlow {
        var finishReason: String? = null
        var metaInfo: ResponseMetaInfo? = null
        val syntheticToolCallIds = mutableMapOf<Int?, String>()
        val syntheticIdAssigned = mutableSetOf<Int?>()

        response.collect { chunk ->
            chunk.choices.firstOrNull()?.let { choice ->
                choice.delta?.content?.let { emitTextDelta(it, choice.index) }
                choice.delta?.reasoningContent?.let { emitReasoningDelta(text = it, index = choice.index) }
                choice.delta?.toolCalls?.forEach { toolCall ->
                    // A streamed call without an id must still get one stable id, otherwise the
                    // tool result generated by Koog receives a different random id and the next
                    // request is rejected. The id is only sent with the first delta so the
                    // builder keeps accumulating the arguments of the same call.
                    val resolvedId = if (toolCall.id != null) {
                        syntheticIdAssigned.add(toolCall.index)
                        toolCall.id
                    } else if (syntheticIdAssigned.add(toolCall.index)) {
                        syntheticToolCallIds.getOrPut(toolCall.index) { UUID.randomUUID().toString() }
                    } else {
                        null
                    }
                    emitToolCallDelta(
                        id = resolvedId,
                        name = toolCall.function?.name,
                        args = toolCall.function?.arguments,
                        index = toolCall.index
                    )
                }

                choice.finishReason?.let { finishReason = it }
            }

            chunk.usage?.let { metaInfo = it.toMetaInfo(clock) }
        }

        emitEnd(finishReason, metaInfo)
    }

    override suspend fun executeMultipleChoices(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): List<LLMChoice> {
        val state = requireChatState()
        return super.executeMultipleChoices(prompt.prepareForModel(model, state), model, tools)
    }

    private fun Prompt.prepareForModel(
        model: LLModel,
        state: CustomServiceChatCompletionSettingsState
    ): Prompt {
        return when {
            model.hasResponsesEndpointCapability() ->
                withParams(params.toCustomOpenAIResponsesParams(state))

            params is OpenAIResponsesParams ->
                withParams(params.toCustomOpenAIParams(state))

            else -> this
        }
    }

    override fun decodeResponse(data: String): OpenAIChatCompletionResponse {
        return json.decodeFromString(data)
    }

    override suspend fun getCodeCompletion(infillRequest: InfillRequest): String {
        val state = requireCodeCompletionState()
        val url = state.url.orEmpty()
        val payload = postCompletionJson(
            client = baseClient,
            url = url,
            headers = replaceCredentialPlaceholders(state.headers, apiKey),
            body = buildCodeCompletionRequestBody(state, infillRequest)
        )

        return if (
            state.infillTemplate == InfillPromptTemplate.CHAT_COMPLETION ||
            state.parseResponseAsChatCompletions
        ) {
            parseOpenAIChatCompletion(payload)
        } else {
            parseOpenAITextCompletion(payload)
        }
    }

    override fun serializeProviderChatRequest(
        messages: List<OpenAIMessage>,
        model: LLModel,
        tools: List<OpenAITool>?,
        toolChoice: OpenAIToolChoice?,
        params: LLMParams,
        stream: Boolean
    ): String {
        val state = requireChatState()
        val isDeepSeek = isDeepSeekModelOrEndpoint(model.id, state.url)
        val isDeepSeekReasoner = isDeepSeekReasonerModel(model.id)
        val customParams: CustomOpenAIParams = params.toCustomOpenAIParams(state)
        val streamRequest = stream && state.shouldStream()
        val preparedMessages = if (isDeepSeek) {
            prepareDeepSeekMessages(
                messages = messages,
                isReasoner = isDeepSeekReasoner,
                hasTools = !tools.isNullOrEmpty()
            )
        } else {
            normalizeOpenAICompatibleMessages(
                messages = messages,
                isDeepSeek = false,
                isReasoner = false
            )
        }
        val additionalProperties = buildCustomOpenAIAdditionalProperties(
            body = state.body,
            messages = preparedMessages,
            streamRequest = streamRequest,
            credential = apiKey,
            json = json
        )
        val responseFormat = if (isDeepSeek && customParams.schema != null) {
            // DeepSeek API doesn't support json_schema response_format and rejects it with 400 Bad Request.
            OpenAIResponseFormat.JsonObject()
        } else {
            createResponseFormat(customParams.schema, model)
        }

        // Never send an empty tools list or toolChoice without tools, which strict endpoints reject with 400.
        val effectiveTools = tools?.takeIf { it.isNotEmpty() }
        val effectiveToolChoice = if (effectiveTools != null) {
            customParams.toolChoice?.toOpenAIToolChoice()
        } else {
            null
        }

        val request = CustomOpenAIChatCompletionRequest(
            messages = preparedMessages,
            model = model.id,
            stream = streamRequest,
            temperature = customParams.temperature,
            tools = effectiveTools,
            toolChoice = effectiveToolChoice,
            topP = customParams.topP,
            topLogprobs = if (isDeepSeek) null else customParams.topLogprobs,
            maxTokens = customParams.maxTokens,
            frequencyPenalty = customParams.frequencyPenalty,
            presencePenalty = customParams.presencePenalty,
            responseFormat = responseFormat,
            stop = customParams.stop,
            logprobs = if (isDeepSeek) null else customParams.logprobs,
            topK = if (isDeepSeek) null else customParams.topK,
            repetitionPenalty = if (isDeepSeek) null else customParams.repetitionPenalty,
            minP = if (isDeepSeek) null else customParams.minP,
            topA = if (isDeepSeek) null else customParams.topA,
            prediction = if (isDeepSeek) null else customParams.speculation?.let { OpenAIStaticContent(Content.Text(it)) },
            transforms = if (isDeepSeek) null else customParams.transforms,
            models = if (isDeepSeek) null else customParams.models,
            route = if (isDeepSeek) null else customParams.route,
            user = customParams.user,
            additionalProperties = additionalProperties,
        )

        return ensureToolCallTypes(
            json.encodeToString(CustomOpenAIChatCompletionRequestSerializer, request),
            json,
            isDeepSeek = isDeepSeek
        ).let { body ->
            applyCustomOpenAIPromptCacheControl(body, state.enablePromptCacheControl)
        }
    }

    private fun buildCodeCompletionRequestBody(
        state: CustomServiceCodeCompletionSettingsState,
        infillRequest: InfillRequest
    ): String {
        return if (state.infillTemplate == InfillPromptTemplate.CHAT_COMPLETION) {
            val messages = listOf(
                mapOf(
                    "role" to "system",
                    "content" to (
                            "You are a code completion assistant. Complete the code between the given prefix and suffix. " +
                                    "Return only the missing code that should be inserted, without any formatting, explanations, or markdown."
                            )
                ),
                mapOf(
                    "role" to "user",
                    "content" to (
                            "<PREFIX>\n${infillRequest.prefix}\n</PREFIX>\n\n" +
                                    "<SUFFIX>\n${infillRequest.suffix}\n</SUFFIX>\n\nComplete:"
                            )
                )
            )
            val transformedBody = state.body.entries.mapNotNull { (key, value) ->
                when (key.lowercase()) {
                    "messages" -> key to messages
                    "prompt", "suffix" -> null
                    "stream" -> key to false
                    else -> key to transformCodeCompletionValue(
                        value = value,
                        template = InfillPromptTemplate.CHAT_COMPLETION,
                        infillRequest = infillRequest
                    )
                }
            }.toMap().toMutableMap()

            if (!transformedBody.containsKey("messages")) {
                transformedBody["messages"] = messages
            }

            JsonMapper.mapper.writeValueAsString(transformedBody)
        } else {
            JsonMapper.mapper.writeValueAsString(
                state.body.entries.associate { (key, value) ->
                    when (key.lowercase()) {
                        "stop" -> key to transformCodeCompletionStopValue(
                            value = value,
                            template = state.infillTemplate,
                            infillRequest = infillRequest
                        )

                        "stream" -> key to false
                        else -> key to transformCodeCompletionValue(
                            value = value,
                            template = state.infillTemplate,
                            infillRequest = infillRequest
                        )
                    }
                }
            )
        }
    }

    private fun replaceCredentialPlaceholders(
        headers: Map<String, String>,
        credential: String?
    ): Map<String, String> {
        return headers.mapValues { (_, value) ->
            if (credential != null && value.contains(CUSTOM_SERVICE_API_KEY_PLACEHOLDER)) {
                value.replace(CUSTOM_SERVICE_API_KEY_PLACEHOLDER, credential)
            } else {
                value
            }
        }
    }

    private fun transformCodeCompletionStopValue(
        value: Any,
        template: InfillPromptTemplate,
        infillRequest: InfillRequest
    ): Any {
        if (value !is String) {
            return transformCodeCompletionValue(value, template, infillRequest)
        }

        if (value.isEmpty()) {
            return value
        }

        return if (value.startsWith("[") && value.endsWith("]")) {
            ObjectMapper().readValue(value, object : TypeReference<List<String>>() {})
        } else {
            value.split(",").map { StringEscapeUtils.unescapeJava(it.trim()) }
        }
    }

    private fun transformCodeCompletionValue(
        value: Any,
        template: InfillPromptTemplate,
        infillRequest: InfillRequest
    ): Any {
        if (value !is String) {
            return when (value) {
                is Map<*, *> -> value.entries
                    .filter { it.key != null }
                    .associate { (nestedKey, nestedValue) ->
                        nestedKey.toString() to transformCodeCompletionValue(
                            value = nestedValue ?: "",
                            template = template,
                            infillRequest = infillRequest
                        )
                    }

                is Iterable<*> -> value.map {
                    transformCodeCompletionValue(it ?: "", template, infillRequest)
                }

                is Array<*> -> value.map {
                    transformCodeCompletionValue(it ?: "", template, infillRequest)
                }

                else -> value
            }
        }

        val replaced = if (value.contains(CUSTOM_SERVICE_API_KEY_PLACEHOLDER)) {
            value.replace(CUSTOM_SERVICE_API_KEY_PLACEHOLDER, apiKey)
        } else {
            value
        }

        return when (replaced) {
            Placeholder.FIM_PROMPT.code -> template.buildPrompt(infillRequest)
            Placeholder.PREFIX.code -> infillRequest.prefix
            Placeholder.SUFFIX.code -> infillRequest.suffix
            else -> replaced.takeIf {
                it.contains(Placeholder.PREFIX.code) || it.contains(Placeholder.SUFFIX.code)
            }?.replace(Placeholder.PREFIX.code, infillRequest.prefix)
                ?.replace(Placeholder.SUFFIX.code, infillRequest.suffix)
                ?: replaced
        }
    }
}

internal fun applyCustomOpenAIPromptCacheControl(body: String, enabled: Boolean): String =
    if (enabled && PromptCacheSettings.isEnabled()) OpenAICacheControlInjector.inject(body) else body

internal fun buildCustomOpenAIAdditionalProperties(
    body: Map<String, Any>,
    messages: List<OpenAIMessage>,
    streamRequest: Boolean,
    credential: String,
    json: Json
): Map<String, JsonElement>? = body
    .filterKeys { it !in CUSTOM_OPENAI_RESERVED_BODY_KEYS }
    .mapValues { (key, value) ->
        transformCustomOpenAIBodyValue(
            key = key,
            value = value,
            streamRequest = streamRequest,
            messages = messages,
            credential = credential,
            json = json
        )
    }
    .takeIf { it.isNotEmpty() }

internal fun transformCustomOpenAIBodyValue(
    key: String?,
    value: Any?,
    streamRequest: Boolean,
    messages: List<OpenAIMessage>,
    credential: String,
    json: Json
): JsonElement {
    return when (value) {
        null -> JsonNull
        is JsonElement -> value
        is String -> when {
            !streamRequest && key == "stream" -> JsonPrimitive(false)
            CustomServicePlaceholders.isMessages(value) -> json.parseToJsonElement(
                json.encodeToString(ListSerializer(OpenAIMessage.serializer()), messages)
            )

            CustomServicePlaceholders.isPrompt(value) -> JsonPrimitive(
                renderCustomOpenAIPrompt(
                    messages,
                    json
                )
            )

            value.contains($$"$CUSTOM_SERVICE_API_KEY") -> {
                JsonPrimitive(value.replace($$"$CUSTOM_SERVICE_API_KEY", credential))
            }

            else -> JsonPrimitive(value)
        }

        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries
                .filter { (nestedKey, _) -> nestedKey != null }
                .associate { (nestedKey, nestedValue) ->
                    nestedKey.toString() to transformCustomOpenAIBodyValue(
                        key = nestedKey.toString(),
                        value = nestedValue,
                        streamRequest = streamRequest,
                        messages = messages,
                        credential = credential,
                        json = json
                    )
                }
        )

        is Iterable<*> -> transformCollectionToJsonArray(value, streamRequest, messages, credential, json)
        is Array<*> -> transformCollectionToJsonArray(value.asIterable(), streamRequest, messages, credential, json)

        else -> JsonPrimitive(value.toString())
    }
}

private fun transformCollectionToJsonArray(
    elements: Iterable<*>,
    streamRequest: Boolean,
    messages: List<OpenAIMessage>,
    credential: String,
    json: Json
): JsonArray = JsonArray(
    elements.map { item ->
        transformCustomOpenAIBodyValue(
            key = null,
            value = item,
            streamRequest = streamRequest,
            messages = messages,
            credential = credential,
            json = json
        )
    }
)

internal fun renderCustomOpenAIPrompt(messages: List<OpenAIMessage>, json: Json): String {
    return messages.joinToString(separator = "\n\n") { message ->
        message.content?.text()?.takeIf { it.isNotBlank() }
            ?: json.encodeToString(OpenAIMessage.serializer(), message)
    }
}

private val FlattenCustomOpenAIAdditionalPropertiesPlugin = createClientPlugin(
    "FlattenCustomOpenAIAdditionalProperties"
) {
    transformRequestBody { _, content, _ ->
        val requestBody = content as? String ?: return@transformRequestBody null
        val flattened = flattenSerializedAdditionalProperties(
            requestBody,
            agentJson
        )
        if (flattened == requestBody) {
            null
        } else {
            TextContent(flattened, ContentType.Application.Json)
        }
    }
}

internal fun flattenSerializedAdditionalProperties(
    requestBody: String,
    json: Json
): String {
    val payload = runCatching { json.parseToJsonElement(requestBody) }.getOrNull()?.jsonObject
        ?: return requestBody
    val additionalProperties = payload["additional_properties"] as? JsonObject
        ?: return requestBody

    val flattened = buildJsonObject {
        payload.entries
            .filterNot { (key, _) -> key == "additional_properties" }
            .forEach { (key, value) -> put(key, value) }
        additionalProperties.entries
            .filterNot { (key, _) -> payload.containsKey(key) }
            .forEach { (key, value) -> put(key, value) }
    }

    return flattened.toString()
}

internal object CustomOpenAIChatCompletionRequestSerializer :
    CustomOpenAIAdditionalPropertiesFlatteningSerializer(CustomOpenAIChatCompletionRequest.serializer())

abstract class CustomOpenAIAdditionalPropertiesFlatteningSerializer(tSerializer: KSerializer<CustomOpenAIChatCompletionRequest>) :
    JsonTransformingSerializer<CustomOpenAIChatCompletionRequest>(tSerializer) {

    private val additionalPropertiesField = "additional_properties"

    private val knownProperties = tSerializer.descriptor.elementNames

    override fun transformSerialize(element: JsonElement): JsonElement {
        val obj = element.jsonObject

        return buildJsonObject {
            obj.entries.asSequence()
                .filterNot { (key, _) -> key == additionalPropertiesField }
                .forEach { (key, value) -> put(key, value) }

            obj[additionalPropertiesField]?.jsonObject?.entries
                ?.filterNot { (key, _) -> obj.containsKey(key) }
                ?.forEach { (key, value) -> put(key, value) }
        }
    }

    override fun transformDeserialize(element: JsonElement): JsonElement {
        val obj = element.jsonObject
        val (known, additional) = obj.entries.partition { (key, _) -> key in knownProperties }

        return buildJsonObject {
            known.forEach { (key, value) -> put(key, value) }

            if (additional.isNotEmpty()) {
                put(
                    additionalPropertiesField,
                    buildJsonObject {
                        additional.forEach { (key, value) -> put(key, value) }
                    }
                )
            }
        }
    }
}

/**
 * Normalizes tool parameter schemas for DeepSeek and strict OpenAI-compatible providers:
 * - Collapses `anyOf` unions (including nullable `[{type: null}, {type: T}]` and wider unions)
 *   into one concrete type; a standalone `{type: null}` becomes a string parameter.
 * - Removes empty `required: []` and `properties: {}` containers (DeepSeek rejects them).
 * - Strips `description: ""` empty string fields inside anyOf branches.
 */
internal fun sanitizeToolSchemaForDeepSeek(element: JsonElement): JsonElement {
    return when (element) {
        is JsonObject -> {
            val anyOf = element["anyOf"] as? JsonArray
            if (anyOf != null) {
                val concrete = anyOf.filterIsInstance<JsonObject>().firstOrNull {
                    it["type"]?.let { type -> (type as? JsonPrimitive)?.content != "null" } == true
                }
                if (concrete != null) {
                    val remainingProps = element.filterKeys { it != "anyOf" }
                    return buildJsonObject {
                        putSanitizedEntries(remainingProps)
                        concrete.forEach { (k, v) ->
                            if (!remainingProps.containsKey(k)) putSanitizedEntry(k, v)
                        }
                    }
                }
                // A union consisting only of null branches is meaningless; send a plain string.
                return buildJsonObject { put("type", JsonPrimitive("string")) }
            }

            val declaredType = (element["type"] as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
            if (declaredType == "null") {
                return buildJsonObject {
                    element.forEach { (k, v) ->
                        if (k == "type") {
                            put("type", JsonPrimitive("string"))
                        } else {
                            putSanitizedEntry(k, v)
                        }
                    }
                }
            }

            buildJsonObject { putSanitizedEntries(element) }
        }
        is JsonArray -> buildJsonArray {
            element.forEach { add(sanitizeToolSchemaForDeepSeek(it)) }
        }
        else -> element
    }
}

private fun JsonObjectBuilder.putSanitizedEntries(entries: Map<String, JsonElement>) {
    entries.forEach { (key, value) -> putSanitizedEntry(key, value) }
}

private fun JsonObjectBuilder.putSanitizedEntry(key: String, value: JsonElement) {
    when (key) {
        "required" -> if (value is JsonArray && value.isEmpty()) {
            // Omit empty required array
        } else {
            put(key, sanitizeToolSchemaForDeepSeek(value))
        }

        "properties" -> if (value is JsonObject && value.isEmpty()) {
            // Omit empty properties map
        } else {
            put(key, sanitizeToolSchemaForDeepSeek(value))
        }

        "description" -> if (value is JsonPrimitive && value.content.isBlank()) {
            // Omit blank descriptions
        } else {
            put(key, sanitizeToolSchemaForDeepSeek(value))
        }

        else -> put(key, sanitizeToolSchemaForDeepSeek(value))
    }
}

/**
 * Ensures that every tool-call entry in `tool_calls` and every entry in `tools` carries an
 * explicit `"type": "function"` field. The koog `OpenAIToolCall`/`OpenAITool` models keep
 * `type` as a body property that is not serialized, while DeepSeek's Chat Completions API
 * requires it to be present.
 *
 * For DeepSeek endpoints, also sanitizes function parameter schemas (simplifies `anyOf` nullability
 * and eliminates empty `required` lists).
 *
 * When [requiredStringFields] is provided, every listed field missing from the request root is added with
 * the given value. It is used as a safety net for wire fields whose name must not be altered by the
 * snake_case naming strategy (e.g. `model`, `stream`), which otherwise makes strict endpoints reject the
 * request with HTTP 422 `missing field`.
 */
internal fun ensureToolCallTypes(
    body: String,
    json: Json,
    isDeepSeek: Boolean = false,
    requiredStringFields: Map<String, String> = emptyMap()
): String {
    val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return body

    fun ensureType(obj: JsonObject): JsonElement {
        val withType = if (obj.containsKey("type")) obj
        else buildJsonObject {
            put("type", JsonPrimitive("function"))
            obj.forEach { (key, value) -> put(key, value) }
        }

        if (!isDeepSeek) return withType

        val functionObj = withType["function"] as? JsonObject ?: return withType
        val parameters = functionObj["parameters"] ?: return withType
        val sanitizedParams = sanitizeToolSchemaForDeepSeek(parameters)

        return buildJsonObject {
            withType.forEach { (k, v) ->
                if (k == "function") {
                    put("function", buildJsonObject {
                        functionObj.forEach { (fk, fv) ->
                            if (fk == "parameters") put("parameters", sanitizedParams)
                            else put(fk, fv)
                        }
                    })
                } else {
                    put(k, v)
                }
            }
        }
    }

    fun transform(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> buildJsonObject {
            value.forEach { (key, child) ->
                when {
                    (key == "tool_calls" || key == "tools") && child is JsonArray -> {
                        put(
                            key,
                            buildJsonArray {
                                child.forEach { entry ->
                                    add((entry as? JsonObject)?.let(::ensureType) ?: transform(entry))
                                }
                            }
                        )
                    }

                    else -> put(key, transform(child))
                }
            }
        }

        is JsonArray -> buildJsonArray { value.forEach { add(transform(it)) } }
        else -> value
    }

    val transformed = transform(root)
    val withRequiredFields = if (requiredStringFields.isEmpty()) {
        transformed
    } else {
        val transformedObject = transformed.jsonObject
        buildJsonObject {
            transformedObject.forEach { (key, value) -> put(key, value) }
            requiredStringFields.forEach { (key, value) ->
                if (!transformedObject.containsKey(key)) put(key, JsonPrimitive(value))
            }
        }
    }

    return withRequiredFields.toString()
}

/**
 * Normalizes the message history before it is serialized for an OpenAI-compatible
 * provider. Consecutive assistant, user, and system turns are merged so the outgoing request
 * strictly alternates roles, avoiding 400 Bad Request errors on strict providers such as DeepSeek.
 * Empty tool-call arguments are coerced to a valid `"{}"` JSON object.
 *
 * For DeepSeek endpoints/models:
 * - `deepseek-chat` (non-reasoner) rejects `reasoning_content` in assistant turns with 400 Bad Request.
 *   Reasoner models (such as `deepseek-reasoner`, `deepseek-r1`, `deepseek-v4-pro`) require reasoning_content
 *   to be preserved when tool calls are passed back.
 * - Assistant messages with `tool_calls` require `content` to be present (e.g. empty string)
 *   to avoid 400 Bad Request on strict parsers.
 */
internal fun normalizeOpenAICompatibleMessages(
    messages: List<OpenAIMessage>,
    isDeepSeek: Boolean = false,
    isReasoner: Boolean = false
): List<OpenAIMessage> {
    val result = mutableListOf<OpenAIMessage>()
    for (message in messages) {
        when (val previous = result.lastOrNull()) {
            is OpenAIMessage.Assistant -> if (message is OpenAIMessage.Assistant) {
                result[result.lastIndex] = mergeAssistantMessages(previous, message)
            } else {
                result += normalizeAssistantMessage(message)
            }
            is OpenAIMessage.User -> if (message is OpenAIMessage.User) {
                result[result.lastIndex] = mergeUserMessages(previous, message)
            } else {
                result += normalizeAssistantMessage(message)
            }
            is OpenAIMessage.System -> if (message is OpenAIMessage.System) {
                result[result.lastIndex] = mergeSystemMessages(previous, message)
            } else {
                result += normalizeAssistantMessage(message)
            }
            else -> result += normalizeAssistantMessage(message)
        }
    }

    if (!isDeepSeek) {
        return result
    }

    return result.map { msg ->
        if (msg is OpenAIMessage.Assistant) {
            val sanitizedReasoning = if (isReasoner) msg.reasoningContent else null
            val sanitizedContent = when {
                msg.content != null -> msg.content
                !msg.toolCalls.isNullOrEmpty() -> Content.Text("")
                else -> null
            }
            if (sanitizedReasoning != msg.reasoningContent || sanitizedContent != msg.content) {
                OpenAIMessage.Assistant(
                    content = sanitizedContent,
                    reasoningContent = sanitizedReasoning,
                    audio = msg.audio,
                    name = msg.name,
                    refusal = msg.refusal,
                    toolCalls = msg.toolCalls,
                    annotations = msg.annotations
                )
            } else {
                msg
            }
        } else {
            msg
        }
    }
}

private fun mergeUserMessages(
    previous: OpenAIMessage.User,
    next: OpenAIMessage.User
): OpenAIMessage.User {
    val prevText = previous.content.text()
    val nextText = next.content.text()
    val combinedText = when {
        prevText.isBlank() -> nextText
        nextText.isBlank() -> prevText
        else -> "$prevText\n\n$nextText"
    }
    return OpenAIMessage.User(
        content = Content.Text(combinedText),
        name = next.name ?: previous.name
    )
}

private fun mergeSystemMessages(
    previous: OpenAIMessage.System,
    next: OpenAIMessage.System
): OpenAIMessage.System {
    val prevText = previous.content.text()
    val nextText = next.content.text()
    val combinedText = when {
        prevText.isBlank() -> nextText
        nextText.isBlank() -> prevText
        else -> "$prevText\n\n$nextText"
    }
    return OpenAIMessage.System(
        content = Content.Text(combinedText),
        name = next.name ?: previous.name
    )
}

private fun normalizeAssistantMessage(message: OpenAIMessage): OpenAIMessage =
    if (message is OpenAIMessage.Assistant) message.withNormalizedToolCalls() else message

private fun OpenAIMessage.Assistant.withNormalizedToolCalls(): OpenAIMessage.Assistant {
    val calls = toolCalls ?: return this
    return OpenAIMessage.Assistant(
        content = content,
        reasoningContent = reasoningContent,
        audio = audio,
        name = name,
        refusal = refusal,
        toolCalls = calls.map { it.withNormalizedArguments() },
        annotations = annotations
    )
}

private fun OpenAIToolCall.withNormalizedArguments(): OpenAIToolCall {
    val arguments = function.arguments.takeIf { it.isNotBlank() } ?: "{}"
    return OpenAIToolCall(
        id = id,
        function = OpenAIFunction(name = function.name, arguments = arguments)
    )
}

private fun mergeAssistantMessages(
    previous: OpenAIMessage.Assistant,
    next: OpenAIMessage.Assistant
): OpenAIMessage.Assistant {
    // A reasoning-only assistant carries its reasoning duplicated into `content` (koog
    // sets both to the same value); detect it so reasoning never leaks into `content`.
    val previousIsPureReasoning = previous.reasoningContent != null &&
        previous.content?.text() == previous.reasoningContent
    val nextIsPureReasoning = next.reasoningContent != null &&
        next.content?.text() == next.reasoningContent

    val mergedContent = when {
        !nextIsPureReasoning && next.content != null -> next.content
        !previousIsPureReasoning && previous.content != null -> previous.content
        else -> null
    }

    // DeepSeek requires every reasoning_content and tool_call from the merged turns to be
    // sent back, so neither side may be dropped. Identical reasoning is not duplicated.
    val mergedReasoning = when {
        previous.reasoningContent == null -> next.reasoningContent
        next.reasoningContent == null -> previous.reasoningContent
        previous.reasoningContent == next.reasoningContent -> previous.reasoningContent
        else -> "${previous.reasoningContent}\n${next.reasoningContent}"
    }
    val mergedToolCalls = (previous.toolCalls.orEmpty() + next.toolCalls.orEmpty())
        .map { it.withNormalizedArguments() }
        .takeIf { it.isNotEmpty() }

    return OpenAIMessage.Assistant(
        content = mergedContent,
        reasoningContent = mergedReasoning,
        audio = next.audio ?: previous.audio,
        name = next.name ?: previous.name,
        refusal = next.refusal ?: previous.refusal,
        toolCalls = mergedToolCalls,
        annotations = next.annotations ?: previous.annotations
    )
}

@Serializable
public class ReasoningAwareStreamDelta(
    val content: String? = null,
    val reasoningContent: String? = null,
    val toolCalls: List<ReasoningAwareToolCall>? = null,
)

@Serializable
public class ReasoningAwareToolCall(
    val index: Int = 0,
    val id: String? = null,
    val function: ReasoningAwareFunction? = null,
)

@Serializable
public class ReasoningAwareFunction(
    val name: String? = null,
    val arguments: String? = null,
)

@Serializable
public class ReasoningAwareStreamChoice(
    val delta: ReasoningAwareStreamDelta? = null,
    val finishReason: String? = null,
    val index: Int = 0,
)

@Serializable
public class ReasoningAwareStreamResponse(
    val choices: List<ReasoningAwareStreamChoice> = emptyList(),
    val usage: CacheAwareUsage? = null,
    // Response-level fields required by Koog's OpenAI base abstractions (streaming frames
    // ignore them, but the DeepSeek client surfaces this DTO as its chat/stream response type).
    override val id: String = "",
    override val model: String = "",
    override val created: Long = 0L,
) : OpenAIBaseLLMStreamResponse

/**
 * OpenAI-compatible usage plus cache counters.
 *
 * The shared client `json` applies [JsonNamingStrategy.SnakeCase], so `promptCacheHitTokens`
 * maps to DeepSeek's `prompt_cache_hit_tokens`, while `promptTokensDetails.cachedTokens`
 * covers the OpenAI `cached_tokens` shape.
 */
@Serializable
public class CacheAwareUsage(
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val totalTokens: Int? = null,
    val promptTokensDetails: PromptTokensDetails? = null,
    val promptCacheHitTokens: Int? = null,
    val promptCacheMissTokens: Int? = null,
    // Anthropic-style counters some routers (routerai.ru) pass through unchanged.
    val cacheReadInputTokens: Int? = null,
    val cacheCreationInputTokens: Int? = null,
)

internal fun CacheAwareUsage?.toMetaInfo(clock: Clock): ResponseMetaInfo = ResponseMetaInfo.create(
    clock = clock,
    totalTokensCount = this?.totalTokens,
    inputTokensCount = this?.promptTokens,
    outputTokensCount = this?.completionTokens,
).withCacheUsage(
    PromptCacheUsage(
        cachedInputTokens = this?.promptTokensDetails?.cachedTokens?.toLong(),
        cacheReadTokens = (this?.promptCacheHitTokens ?: this?.cacheReadInputTokens)?.toLong(),
        cacheCreationTokens = this?.cacheCreationInputTokens?.toLong(),
    )
)

/**
 * OpenAI-compatible `/models` listing response used by the DeepSeek client.
 */
@Serializable
internal class OpenAIModelsResponse(
    val data: List<OpenAIModelData> = emptyList(),
)

@Serializable
internal class OpenAIModelData(
    val id: String = "",
)

/**
 * Wire DTOs of the non-streaming DeepSeek chat completion used by the native DeepSeek client.
 *
 * They intentionally keep the `reasoningContent` field of stream deltas (in addition to the usual
 * chat-response shape) so that `reasoning_content` is not detached from the tool calls of the same
 * assistant turn — otherwise DeepSeek rejects the next request with HTTP 400.
 */
@Serializable
class DeepSeekChatResponse(
    val choices: List<DeepSeekChatChoice> = emptyList(),
    val usage: CacheAwareUsage? = null,
    override val id: String = "",
    override val model: String = "",
    override val created: Long = 0L,
    val systemFingerprint: String = "",
) : OpenAIBaseLLMResponse

@Serializable
class DeepSeekChatChoice(
    val message: DeepSeekChatMessage = DeepSeekChatMessage(),
    val finishReason: String? = null,
    val index: Int = 0,
)

@Serializable
class DeepSeekChatMessage(
    val role: String? = null,
    val content: String? = null,
    val reasoningContent: String? = null,
    val toolCalls: List<ReasoningAwareToolCall>? = null,
)

/**
 * OpenAI-compatible chat-completions request used by the native DeepSeek client. Any
 * provider-specific controls carried through [additionalProperties] (e.g. `thinking`,
 * `reasoning_effort`) are emitted at the JSON top level by [ReasoningAwareChatCompletionRequestSerializer].
 *
 * Wire names are pinned with [SerialName] on purpose. The shared `json` from Koog's
 * `AbstractOpenAILLMClient` applies `JsonNamingStrategy.SnakeCase`, which renames *every* property of
 * the descriptor, including the `model`/`stream` overrides. With kotlinx-serialization 1.6.x the
 * strategy is applied to strategy-backed properties by their fallback name instead of the name in
 * the serial descriptor, so the request used to be sent as `{"model_id": ..., "is_stream": ...}` and
 * DeepSeek rejected it with HTTP 422 `missing field 'model'`. [SerialName] takes precedence over the
 * naming strategy.
 */
@Serializable
internal class ReasoningAwareChatCompletionRequest(
    @SerialName("messages")
    val messages: List<OpenAIMessage>,
    @SerialName("model")
    val modelId: String,
    @SerialName("stream")
    val isStream: Boolean? = null,
    @SerialName("temperature")
    override val temperature: Double? = null,
    @SerialName("tools")
    val tools: List<OpenAITool>? = null,
    @SerialName("tool_choice")
    val toolChoice: OpenAIToolChoice? = null,
    @SerialName("top_p")
    override val topP: Double? = null,
    @SerialName("top_logprobs")
    override val topLogprobs: Int? = null,
    @SerialName("max_tokens")
    val maxTokens: Int? = null,
    @SerialName("frequency_penalty")
    val frequencyPenalty: Double? = null,
    @SerialName("presence_penalty")
    val presencePenalty: Double? = null,
    @SerialName("response_format")
    val responseFormat: OpenAIResponseFormat? = null,
    @SerialName("stop")
    val stop: List<String>? = null,
    @SerialName("logprobs")
    val logprobs: Boolean? = null,
    @SerialName("additionalProperties")
    val additionalProperties: Map<String, JsonElement>? = null,
) : OpenAIBaseLLMRequest {
    override val model: String get() = modelId
    override val stream: Boolean? get() = isStream
}

/**
 * Possible wire names of the [ReasoningAwareChatCompletionRequest.additionalProperties] container.
 * The shared `json` applies `JsonNamingStrategy.SnakeCase`, which may rename the container to
 * `additional_properties`, while plain (non-renamed) configurations keep `additionalProperties`.
 */
private val ADDITIONAL_PROPERTIES_FIELD_NAMES = setOf("additionalProperties", "additional_properties")

/**
 * Serializer for [ReasoningAwareChatCompletionRequest] that flattens
 * [ReasoningAwareChatCompletionRequest.additionalProperties] into the top-level JSON object.
 *
 * The `additionalProperties` container is never sent: its entries (`thinking`, `reasoning_effort`,
 * custom body fields, ...) are lifted to the request root. Fields already present at the root
 * (`model`, `stream`, `messages`, ...) are not overridden by the flattened entries.
 */
internal object ReasoningAwareChatCompletionRequestSerializer :
    JsonTransformingSerializer<ReasoningAwareChatCompletionRequest>(
        ReasoningAwareChatCompletionRequest.serializer()
    ) {
    override fun transformSerialize(element: JsonElement): JsonElement {
        val obj = element.jsonObject
        val extra = obj.entries.firstOrNull { it.key in ADDITIONAL_PROPERTIES_FIELD_NAMES }?.value as? JsonObject
            ?: return obj
        return buildJsonObject {
            obj.forEach { (key, value) ->
                if (key !in ADDITIONAL_PROPERTIES_FIELD_NAMES) put(key, value)
            }
            extra.forEach { (key, value) ->
                val alreadyPresent = key !in ADDITIONAL_PROPERTIES_FIELD_NAMES && obj.containsKey(key)
                if (!alreadyPresent) put(key, value)
            }
        }
    }
}

internal fun isDeepSeekModelOrEndpoint(modelId: String?, url: String?): Boolean {
    val model = modelId?.lowercase().orEmpty()
    val endpoint = url?.lowercase().orEmpty()
    return model.contains("deepseek") || endpoint.contains("deepseek")
}

internal fun isDeepSeekReasonerModel(modelId: String?): Boolean {
    val model = modelId?.lowercase().orEmpty()
    return model.contains("reasoner") ||
        model.contains("r1") ||
        model.contains("deepseek-v4") ||
        model.contains("reasoning") ||
        // DeepSeek Flash has thinking enabled by default as well.
        model.contains("flash")
}

internal fun extractDetailedErrorMessage(e: Throwable): String {
    val koogException = generateSequence(e) { it.cause }
        .filterIsInstance<KoogHttpClientException>()
        .firstOrNull()

    val statusCode = koogException?.statusCode
    val errorBody = koogException?.errorBody

    if (!errorBody.isNullOrBlank()) {
        val parsedMessage = extractProviderErrorMessage(errorBody)
        val statusPrefix = if (statusCode != null) " (HTTP $statusCode)" else ""
        return if (!parsedMessage.isNullOrBlank()) {
            "Provider error$statusPrefix: $parsedMessage"
        } else {
            "Provider error$statusPrefix: ${errorBody.trim()}"
        }
    }

    val sseException = generateSequence(e) { it.cause }
        .filterIsInstance<SSEClientException>()
        .firstOrNull()
    if (sseException != null) {
        val status = sseException.response?.status?.value
        val statusMsg = if (status != null) " (HTTP $status)" else ""

        // The SSE plugin throws before the body is handed to Koog, so prefer the body captured
        // by the failed-response interceptor over the generic "Expected status code 200" text.
        val recordedBody = HttpClientProvider.recordedFailedResponseBody(sseException.response)
        if (!recordedBody.isNullOrBlank()) {
            val parsedMessage = extractProviderErrorMessage(recordedBody)
            return if (!parsedMessage.isNullOrBlank()) {
                "Provider error$statusMsg: $parsedMessage"
            } else {
                "Provider error$statusMsg: ${recordedBody.trim()}"
            }
        }

        return "Streaming error$statusMsg: ${sseException.message ?: "Connection failed"}"
    }

    return e.message ?: "Unknown client error"
}

internal fun extractProviderErrorMessage(body: String): String? {
    return runCatching {
        val json = agentJson.parseToJsonElement(body).jsonObject
        when (val errorObj = json["error"]) {
            is JsonObject -> errorObj["message"]?.jsonPrimitive?.contentOrNull
                ?: errorObj["detail"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> errorObj.contentOrNull
            else -> json["message"]?.jsonPrimitive?.contentOrNull
                ?: json["detail"]?.jsonPrimitive?.contentOrNull
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

/**
 * Marker returned by the tolerant SSE decoder for payloads that must be skipped.
 * Streaming chunk processors compare by identity and drop it instead of failing the stream.
 */
internal val DroppableStreamChunk = ReasoningAwareStreamResponse()

private const val MAX_LOGGED_CHUNK_LENGTH = 1000

/**
 * Normalizes a single SSE data payload:
 * - trims surrounding whitespace and a leading UTF-8 BOM;
 * - strips SSE field prefixes (`data:`, `event:`, `id:`, `retry:`) that some providers leave in
 *   the payload instead of the transport, including multi-line `data:` events;
 * - returns `null` for empty payloads and for the `[DONE]` terminator.
 */
internal fun normalizeStreamingPayload(raw: String?): String? {
    val value = raw?.trim()?.trimStart('\uFEFF') ?: return null
    if (value.isEmpty()) return null

    val dataLines = value.lineSequence()
        .map { it.trim() }
        .mapNotNull { line ->
            when {
                line.isEmpty() -> null
                line.startsWith("data:", ignoreCase = true) -> line.substringAfter(':').trimStart()
                line.startsWith("event:", ignoreCase = true) ||
                        line.startsWith("id:", ignoreCase = true) ||
                        line.startsWith("retry:", ignoreCase = true) -> null

                else -> line
            }
        }
        .filter { it.isNotEmpty() }

    val payload = dataLines.joinToString("\n").trim()
    if (payload.isEmpty() || payload.equals("[DONE]", ignoreCase = true)) return null
    return payload
}

/**
 * Decodes a streaming chunk tolerantly. A malformed or partial chunk is reported through
 * [onInvalidPayload] and skipped instead of aborting the whole stream.
 *
 * When one SSE event carries several line-separated JSON objects, the valid ones are merged so
 * that one bad line does not swallow the valid deltas around it.
 */
internal fun decodeReasoningAwareStreamChunk(
    raw: String?,
    json: Json,
    onInvalidPayload: (message: String) -> Unit,
): ReasoningAwareStreamResponse? {
    val payload = normalizeStreamingPayload(raw) ?: return null

    val direct = runCatching { json.decodeFromString<ReasoningAwareStreamResponse>(payload) }
    direct.getOrNull()?.let { return it }

    decodeConcatenatedStreamChunks(payload, json)?.let { return it }

    val error = direct.exceptionOrNull()
    onInvalidPayload(
        "Skipping unparseable streaming chunk: " +
                "${error?.let { "${it::class.simpleName}: ${it.message}" } ?: "unknown error"}; " +
                "payload=${payload.take(MAX_LOGGED_CHUNK_LENGTH)}"
    )
    return null
}

private fun decodeConcatenatedStreamChunks(
    payload: String,
    json: Json,
): ReasoningAwareStreamResponse? {
    val lines = payload.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.size <= 1) return null

    val decoded = lines.mapNotNull { line ->
        runCatching { json.decodeFromString<ReasoningAwareStreamResponse>(line) }.getOrNull()
    }
    if (decoded.isEmpty()) return null
    return mergeStreamResponses(decoded)
}

private fun mergeStreamResponses(
    responses: List<ReasoningAwareStreamResponse>
): ReasoningAwareStreamResponse = ReasoningAwareStreamResponse(
    choices = responses.flatMap { it.choices },
    usage = responses.lastOrNull { it.usage != null }?.usage,
    id = responses.firstOrNull { it.id.isNotEmpty() }?.id ?: "",
    model = responses.firstOrNull { it.model.isNotEmpty() }?.model ?: "",
    created = responses.firstNotNullOfOrNull { response -> response.created.takeIf { it != 0L } } ?: 0L,
)
