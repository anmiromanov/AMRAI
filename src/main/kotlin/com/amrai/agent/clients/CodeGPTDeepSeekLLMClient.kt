package com.amrai.agent.clients

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.get
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.executor.clients.deepseek.DeepSeekClientSettings
import ai.koog.prompt.executor.clients.openai.base.AbstractOpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.OpenAICompatibleToolDescriptorSchemaGenerator
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.executor.clients.openai.base.models.OpenAITool
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIResponseFormat
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolChoice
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
import com.amrai.agent.clients.ReasoningAwareChatCompletionRequest
import com.amrai.agent.clients.ReasoningAwareChatCompletionRequestSerializer
import com.amrai.codecompletions.InfillRequest
import com.amrai.settings.configuration.ReasoningEffortDefaults
import com.amrai.settings.configuration.ReasoningEffortLevel
import com.amrai.settings.configuration.resolveReasoningEffortLevel
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.time.Clock

/**
 * DeepSeek client used by AMRAI.
 *
 * Koog's `DeepSeekLLMClient` is `final` and keeps its wire DTOs `internal`, so this client mirrors
 * Koog's OpenAI-compatible base and adds the behaviour the plugin relies on:
 * - `reasoning_content` stream deltas are emitted as reasoning [StreamFrame]s (Koog drops them);
 * - DeepSeek thinking controls (`thinking` / `reasoning_effort`) are injected into every request;
 * - assistant turns keep their `reasoning_content` inside the current tool loop, which DeepSeek
 *   requires whenever `tools` are present (otherwise the API answers with HTTP 400), while
 *   completed turns drop it to save tokens and keep the prefix cache stable;
 * - FIM code completion through the beta `/beta/completions` endpoint.
 *
 * Streaming uses [ReasoningAwareStreamResponse]: the shared `json` applies
 * `JsonNamingStrategy.SnakeCase`, so `reasoningContent` maps to the `reasoning_content` field.
 */
class CodeGPTDeepSeekLLMClient private constructor(
    private val apiKey: String,
    baseUrl: String,
    private val model: String,
    private val fimClient: HttpClient,
    configuredHttpClient: KoogHttpClient,
    clock: Clock,
) : AbstractOpenAILLMClient<DeepSeekChatResponse, ReasoningAwareStreamResponse>(
    settings = DeepSeekClientSettings(baseUrl = baseUrl),
    httpClient = configuredHttpClient,
    clock = clock,
    logger = chatLogger,
    toolsConverter = OpenAICompatibleToolDescriptorSchemaGenerator(),
), CodeCompletionCapable {

    constructor(
        apiKey: String,
        baseUrl: String,
        model: String = DEFAULT_CODE_COMPLETION_MODEL,
        baseClient: HttpClient = HttpClientProvider.createHttpClient(),
        clock: Clock = Clock.System,
    ) : this(
        apiKey = apiKey,
        baseUrl = baseUrl,
        model = model,
        fimClient = baseClient,
        configuredHttpClient = createConfiguredHttpClient(
            apiKey = apiKey,
            settings = DeepSeekClientSettings(baseUrl = baseUrl),
            logger = chatLogger,
            baseClient = baseClient,
            clientName = CLIENT_NAME,
        ),
        clock = clock,
    )

    private val normalizedBaseUrl: String = baseUrl.trimEnd('/')

    // `chatCompletionsPath` is private in Koog's AbstractOpenAILLMClient, so keep our own copy
    // for the SSE request path (mirrors DeepSeekClientSettings.chatCompletionsPath).
    private val chatCompletionsPath: String = DeepSeekClientSettings().chatCompletionsPath
    private val modelsPath: String = DeepSeekClientSettings().modelsPath

    override val clientName: String = CLIENT_NAME

    override fun llmProvider(): LLMProvider = LLMProvider.DeepSeek

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): List<Message.Response> {
        return try {
            // Tool calls streamed without an id would be paired with a random id generated by
            // Koog's prompt mapping, which never matches the corresponding tool result.
            super.execute(prompt, model, tools).withStableToolCallIds()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorDetails = extractDetailedErrorMessage(e)
            chatLogger.error(e) { "DeepSeek execute failed: $errorDetails" }
            throw LLMClientException(clientName = clientName, message = errorDetails, cause = e)
        }
    }

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> {
        model.requireCapability(LLMCapability.Completion)

        val messages = convertPromptToMessages(prompt, model)
        val request = serializeProviderChatRequest(
            messages = messages,
            model = model,
            tools = tools.takeIf { it.isNotEmpty() }?.map { it.toOpenAIChatTool() },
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
                        chatLogger.warn { message }
                    } ?: DroppableStreamChunk
                },
                processStreamingChunk = { chunk -> chunk.takeIf { it !== DroppableStreamChunk } }
            ).collect { send(it) }
        }
            .catch { e ->
                if (e is CancellationException) throw e
                val errorDetails = extractDetailedErrorMessage(e)
                chatLogger.error(e) {
                    "DeepSeek streaming request failed: $errorDetails; " +
                        "messages=${describeRequestMessages(request, json)}"
                }
                throw LLMClientException(clientName = clientName, message = errorDetails, cause = e)
            }
            .let(::processProviderStreamingResponse)
            .requireEndFrame()
    }

    override fun serializeProviderChatRequest(
        messages: List<OpenAIMessage>,
        model: LLModel,
        tools: List<OpenAITool>?,
        toolChoice: OpenAIToolChoice?,
        params: LLMParams,
        stream: Boolean
    ): String = serializeProviderChatRequest(
        messages = messages,
        model = model,
        tools = tools,
        toolChoice = toolChoice,
        params = params,
        stream = stream,
        reasoningEffortLevel = resolveReasoningEffortLevel(),
    )

    internal fun serializeProviderChatRequest(
        messages: List<OpenAIMessage>,
        model: LLModel,
        tools: List<OpenAITool>?,
        toolChoice: OpenAIToolChoice?,
        params: LLMParams,
        stream: Boolean,
        reasoningEffortLevel: ReasoningEffortLevel,
    ): String {
        // DeepSeek requires a strictly alternating history and wants reasoning_content only inside
        // the active tool loop; prepareDeepSeekMessages drops it from completed turns.
        val thinkingModel = isDeepSeekReasonerModel(model.id)
        val preparedMessages = prepareDeepSeekMessages(
            messages = messages,
            isReasoner = thinkingModel,
            hasTools = !tools.isNullOrEmpty()
        )
        // Non-reasoner models such as `deepseek-chat` reject thinking controls with HTTP 400.
        val effectiveParams = if (thinkingModel) {
            params.withDeepSeekThinkingControls(reasoningEffortLevel)
        } else {
            params
        }
        val body = buildDeepSeekBody(
            messages = preparedMessages,
            model = model,
            tools = tools,
            toolChoice = toolChoice,
            params = effectiveParams,
            stream = stream,
        )
        return ensureToolCallTypes(
            body,
            json,
            isDeepSeek = true,
            requiredStringFields = mapOf("model" to model.id)
        )
    }

    /**
     * Mirrors Koog's `DeepSeekLLMClient.serializeProviderChatRequest` wire format. The DeepSeek
     * request DTO and its serializer are `internal` in Koog, so the equivalent OpenAI-compatible
     * request is assembled from the public base models instead.
     */
    private fun buildDeepSeekBody(
        messages: List<OpenAIMessage>,
        model: LLModel,
        tools: List<OpenAITool>?,
        toolChoice: OpenAIToolChoice?,
        params: LLMParams,
        stream: Boolean,
    ): String {
        val request = ReasoningAwareChatCompletionRequest(
            messages = messages,
            modelId = model.id,
            isStream = stream,
            temperature = params.temperature,
            tools = tools?.takeIf { it.isNotEmpty() },
            toolChoice = if (tools.isNullOrEmpty()) null else toolChoice ?: params.toolChoice?.toOpenAIToolChoice(),
            topP = null,
            topLogprobs = null,
            maxTokens = params.maxTokens,
            responseFormat = createResponseFormat(params.schema, model),
            additionalProperties = params.additionalProperties,
        )
        // Use the transforming serializer so `additionalProperties` (thinking controls, custom
        // fields) is flattened into the request body root instead of a nested object.
        return json.encodeToString(ReasoningAwareChatCompletionRequestSerializer, request)
    }

    /**
     * The DeepSeek API only supports `json_object` structured output (no `json_schema`), so any
     * requested JSON schema is downgraded to `{"type":"json_object"}`.
     */
    override fun createResponseFormat(schema: LLMParams.Schema?, model: LLModel): OpenAIResponseFormat? =
        when (schema) {
            is LLMParams.Schema.JSON -> OpenAIResponseFormat.JsonObject()
            null -> null
        }

    override fun decodeResponse(data: String): DeepSeekChatResponse =
        try {
            json.decodeFromString(data)
        } catch (e: Exception) {
            chatLogger.info { "DeepSeek chat decode failed: $e; payload=${data.take(2000)}" }
            throw e
        }

    override fun decodeStreamingResponse(data: String): ReasoningAwareStreamResponse =
        decodeReasoningAwareStreamChunk(data, json) { message -> chatLogger.warn { message } }
            ?: ReasoningAwareStreamResponse()

    override fun processProviderChatResponse(response: DeepSeekChatResponse): List<LLMChoice> {
        require(response.choices.isNotEmpty()) { "Empty choices in response" }
        val metaInfo = response.usage.toMetaInfo(clock)
        return response.choices.map { choice ->
            choice.toMessageResponses(choice.finishReason, metaInfo)
        }
    }
    override fun processStreamingResponse(
        response: Flow<ReasoningAwareStreamResponse>
    ): Flow<StreamFrame> = processProviderStreamingResponse(response)

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult {
        chatLogger.warn { "Moderation is not supported by the DeepSeek API" }
        throw UnsupportedOperationException("Moderation is not supported by the DeepSeek API.")
    }

    /**
     * Lists the models exposed by the DeepSeek `/models` endpoint. Koog's DeepSeek response DTO is
     * `internal`, so the payload is decoded into the matching OpenAI-compatible list response.
     */
    override suspend fun models(): List<LLModel> {
        val response = try {
            httpClient.get(
                path = modelsPath,
                responseType = OpenAIModelsResponse::class
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorDetails = extractDetailedErrorMessage(e)
            chatLogger.error(e) { "DeepSeek model listing failed: $errorDetails" }
            throw LLMClientException(clientName = clientName, message = errorDetails, cause = e)
        }
        return response.data.map { LLModel(provider = llmProvider(), id = it.id) }
    }

    override suspend fun embed(text: String, model: LLModel): List<Double> =
        throw UnsupportedOperationException("Embedding is not supported by the DeepSeek API.")

    override suspend fun embed(inputs: List<String>, model: LLModel): List<List<Double>> =
        throw UnsupportedOperationException("Embedding is not supported by the DeepSeek API.")

    override suspend fun getCodeCompletion(infillRequest: InfillRequest): String {
        val endpoint = "$normalizedBaseUrl/beta/completions"
        val response = try {
            fimClient.preparePost(endpoint) {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                if (apiKey.isNotBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $apiKey")
                }
                setBody(buildOpenAIStyleCompletionBody(this@CodeGPTDeepSeekLLMClient.model, infillRequest))
            }.execute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw CodeCompletionClientException(0, extractDetailedErrorMessage(e))
        }

        return handleCompletionResponse(response)
    }

    private suspend fun handleCompletionResponse(response: HttpResponse): String {
        val payload = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw CodeCompletionClientException(response.status.value, payload)
        }
        return parseOpenAITextCompletion(payload)
    }

    /**
     * Emits reasoning deltas (which Koog drops) in addition to the usual text/tool-call deltas.
     *
     * A DeepSeek stream sends `reasoning_content` across many chunks that together form a single
     * thinking block. The frames follow Koog's [StreamFrameFlowBuilder] contract: every chunk
     * produces a [StreamFrame.ReasoningDelta], and exactly one cumulative
     * [StreamFrame.ReasoningComplete] is emitted when the reasoning segment closes (a text delta, a
     * tool call or the end of the stream arrives). Emitting a `ReasoningComplete` per chunk (as the
     * previous implementation did) split the reasoning into many one-chunk segments, each of which
     * the UI rendered into a separate thinking panel, so only the last chunk stayed visible.
     *
     * Tool call deltas accumulate into a single synthetic id and the complete frame is emitted
     * explicitly, so streamed tool calls never lose their arguments or their id.
     */
    private fun processProviderStreamingResponse(
        response: Flow<ReasoningAwareStreamResponse>
    ): Flow<StreamFrame> = flow {
        var finishReason: String? = null
        var metaInfo: ResponseMetaInfo? = null
        val pendingToolCalls = mutableMapOf<Int?, StreamFrame.ToolCallDelta>()
        val toolCallIds = mutableMapOf<Int?, String>()

        // Accumulated reasoning for the currently open thinking segment, keyed by choice index.
        var pendingReasoningIndex: Int? = null
        val pendingReasoning = StringBuilder()
        var hasPendingReasoning = false

        suspend fun kotlinx.coroutines.flow.FlowCollector<StreamFrame>.flushReasoning() {
            if (!hasPendingReasoning) return
            emit(
                StreamFrame.ReasoningComplete(
                    id = null,
                    text = listOf(pendingReasoning.toString()),
                    summary = null,
                    encrypted = null,
                    index = pendingReasoningIndex,
                )
            )
            pendingReasoning.setLength(0)
            hasPendingReasoning = false
            pendingReasoningIndex = null
        }

        response.collect { chunk ->
            chunk.choices.firstOrNull()?.let { choice ->
                // An explicitly empty reasoning_content must still produce a reasoning message:
                // DeepSeek rejects a missing field on the next tool-loop request, while "" is valid.
                choice.delta?.reasoningContent?.let {
                    if (!hasPendingReasoning) {
                        pendingReasoningIndex = choice.index
                        hasPendingReasoning = true
                    }
                    pendingReasoning.append(it)
                    emit(StreamFrame.ReasoningDelta(id = null, text = it, summary = null, index = choice.index))
                }
                choice.delta?.content?.takeIf { it.isNotEmpty() }?.let {
                    // Text starts a new reasoning-free segment, so close the reasoning block first.
                    flushReasoning()
                    emit(StreamFrame.TextDelta(it, choice.index))
                }
                choice.delta?.toolCalls?.forEach { toolCall ->
                    val key = toolCall.index
                    val previous = pendingToolCalls[key]
                    toolCall.id?.takeIf { it.isNotBlank() }?.let { toolCallIds[key] = it }
                    // DeepSeek may omit `id` from a streamed tool call. Koog would otherwise
                    // generate independent random ids for the call and its result; keep one
                    // synthetic id per call instead.
                    val resolvedId = toolCallIds.getOrPut(key) { UUID.randomUUID().toString() }
                    val delta = StreamFrame.ToolCallDelta(
                        id = resolvedId,
                        name = toolCall.function?.name ?: previous?.name,
                        content = (previous?.content.orEmpty() + toolCall.function?.arguments.orEmpty())
                            .takeIf { it.isNotEmpty() },
                        index = key,
                    )
                    pendingToolCalls[key] = delta
                    emit(delta)
                }
                choice.finishReason?.let { finishReason = it }
            }
            chunk.usage?.let { metaInfo = it.toMetaInfo(clock) }
        }

        // Close the trailing reasoning block before the (completed) tool calls and stream end.
        flushReasoning()

        pendingToolCalls.values.forEach { toolCall ->
            emit(
                StreamFrame.ToolCallComplete(
                    id = toolCall.id,
                    name = toolCall.name.orEmpty(),
                    content = toolCall.content.orEmpty(),
                    index = toolCall.index,
                )
            )
        }

        val meta = metaInfo
        emit(StreamFrame.End(finishReason, meta ?: ResponseMetaInfo.Empty))
    }

    /**
     * Reasoning is kept as a standalone [Message.Reasoning]; [withAttachedReasoningContent] merges it
     * back into the assistant tool-call turn if the mapped history keeps the two turns apart.
     */
    private fun DeepSeekChatChoice.toMessageResponses(
        finishReason: String?,
        metaInfo: ResponseMetaInfo
    ): List<Message.Response> {
        val responses = mutableListOf<Message.Response>()
        message.reasoningContent?.let {
            responses += Message.Reasoning(content = it, metaInfo = metaInfo)
        }
        message.toolCalls?.forEach { call ->
            val name = call.function?.name ?: return@forEach
            val arguments = call.function.arguments?.takeIf { it.isNotEmpty() } ?: "{}"
            responses += Message.Tool.Call(
                id = call.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                tool = name,
                content = arguments,
                metaInfo = metaInfo,
            )
        }
        message.content?.takeIf { it.isNotEmpty() }?.let {
            responses += Message.Assistant(content = it, finishReason = finishReason, metaInfo = metaInfo)
        }
        if (responses.isEmpty()) {
            if (finishReason != null) {
                responses += Message.Assistant("", metaInfo, finishReason)
            } else {
                val error = LLMClientException(clientName, "Unexpected response: no tool calls and no content")
                chatLogger.error(error) { error.message }
                throw error
            }
        }
        return responses
    }

    private fun LLMParams.withDeepSeekThinkingControls(level: ReasoningEffortLevel): LLMParams {
        val reasoningEffort = level.toDeepSeekReasoningEffort(ReasoningEffortDefaults.DEEPSEEK)
        val thinkingProperties = deepSeekThinkingProperties(
            thinkingEnabled = reasoningEffort != null,
            reasoningEffort = reasoningEffort,
        ) ?: return this
        val merged = (additionalProperties ?: emptyMap()) + thinkingProperties
        return withAdditionalProperties(merged)
    }

    private fun LLMParams.withAdditionalProperties(properties: Map<String, JsonElement>): LLMParams =
        LLMParams(
            temperature = temperature,
            maxTokens = maxTokens,
            numberOfChoices = numberOfChoices,
            speculation = speculation,
            schema = schema,
            toolChoice = toolChoice,
            user = user,
            additionalProperties = properties,
        )

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEFAULT_CODE_COMPLETION_MODEL = "deepseek-flash"

        private const val CLIENT_NAME = "DeepSeekLLMClient"

        private val chatLogger = KotlinLogging.logger { }

        /**
         * DeepSeek reasoning controls sent with every chat request. Thinking stays enabled unless
         * the user selected "off", and the reasoning effort follows the configured level (DeepSeek
         * defaults to "high"). Returning these as additional properties lets Koog's serializer
         * place them at the top level of the request body.
         */
        internal fun deepSeekThinkingProperties(
            thinkingEnabled: Boolean = true,
            reasoningEffort: String? = ReasoningEffortDefaults.DEEPSEEK,
        ): Map<String, JsonElement>? {
            return buildMap {
                put(
                    "thinking",
                    buildJsonObject { put("type", if (thinkingEnabled) "enabled" else "disabled") }
                )
                if (thinkingEnabled && reasoningEffort != null) {
                    put("reasoning_effort", JsonPrimitive(reasoningEffort))
                }
            }
        }

        /**
         * Serializes the request body the way the real client does on a non-streaming request.
         * Exposed so that unit tests can verify the wire contract without running the full agent.
         */
        internal fun buildChatRequestBody(
            messages: List<OpenAIMessage>,
            params: LLMParams = LLMParams(),
            tools: List<OpenAITool>? = null,
            modelId: String = "deepseek-flash",
            stream: Boolean = false,
            reasoningEffortLevel: ReasoningEffortLevel = resolveReasoningEffortLevel(),
        ): String {
            val client = CodeGPTDeepSeekLLMClient(
                apiKey = "test",
                baseUrl = DEFAULT_BASE_URL,
                baseClient = HttpClient(),
            )
            return try {
                client.serializeProviderChatRequest(
                    messages = messages,
                    model = LLModel(LLMProvider.DeepSeek, modelId),
                    tools = tools,
                    toolChoice = null,
                    params = params,
                    stream = stream,
                    reasoningEffortLevel = reasoningEffortLevel,
                )
            } finally {
                (client as LLMClient).close()
            }
        }

        /**
         * Serializes a prompt end-to-end through the same conversion and normalization path the
         * client uses on a real request. Exposed for history-shape tests.
         */
        internal fun buildPromptRequestBody(
            prompt: Prompt,
            modelId: String = "deepseek-flash",
            stream: Boolean = false,
            tools: List<OpenAITool>? = null,
            reasoningEffortLevel: ReasoningEffortLevel = resolveReasoningEffortLevel(),
        ): String {
            val client = CodeGPTDeepSeekLLMClient(
                apiKey = "test",
                baseUrl = DEFAULT_BASE_URL,
                baseClient = HttpClient(),
            )
            return try {
                val model = LLModel(LLMProvider.DeepSeek, modelId)
                val messages = client.convertPromptToMessages(prompt, model)
                client.serializeProviderChatRequest(
                    messages = messages,
                    model = model,
                    tools = tools,
                    toolChoice = null,
                    params = prompt.params,
                    stream = stream,
                    reasoningEffortLevel = reasoningEffortLevel,
                )
            } finally {
                (client as LLMClient).close()
            }
        }
    }
}
