package com.amrai.agent.strategy

import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.entity.AIAgentGraphStrategy
import ai.koog.agents.core.agent.session.AIAgentLLMWriteSession
import ai.koog.agents.core.dsl.builder.AIAgentEdgeBuilderIntermediate
import ai.koog.agents.core.dsl.builder.EdgeTransformationDslMarker
import ai.koog.agents.core.dsl.builder.node
import ai.koog.agents.core.dsl.builder.strategy
import ai.koog.agents.core.dsl.extension.*
import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.agents.core.environment.result
import ai.koog.agents.features.tokenizer.feature.tokenizer
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.toMessageResponses
import ai.koog.prompt.tokenizer.PromptTokenizer
import com.intellij.openapi.project.Project
import com.amrai.ReferencedFile
import com.amrai.agent.AgentEvents
import com.amrai.agent.AgentUsageEvent
import com.amrai.agent.MessageWithContext
import com.amrai.agent.cache.promptCacheUsage
import com.amrai.agent.clients.CustomOpenAILLMClient
import com.amrai.agent.credits.extractCreditsSnapshot
import com.amrai.agent.normalizeToolArgumentsJson
import com.amrai.completions.CompletionRequestUtil
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.agent.AgentCreditsEvent
import com.amrai.ui.textarea.TagProcessorFactory
import com.amrai.ui.textarea.header.tag.TagDetails
import com.amrai.util.file.FileUtil
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.*
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import com.amrai.conversations.message.Message as ChatMessage

private val logger = KotlinLogging.logger { }

internal interface AgentRunStrategyProvider {
    fun build(
        project: Project,
        executor: PromptExecutor,
        pendingMessageQueue: ArrayDeque<MessageWithContext>,
        historyCompressionConfig: HistoryCompressionConfig,
        events: AgentEvents,
        sessionId: String,
        provider: ServiceType,
        stream: Boolean
    ): AIAgentGraphStrategy<MessageWithContext, String>
}

data class HistoryCompressionConfig(
    val isLimitExceeded: (Prompt, PromptTokenizer) -> Boolean,
    val compressionStrategy: HistoryCompressionStrategy
)

internal const val SINGLE_RUN_NODE_CALL_LLM = "call_llm"

internal class SingleRunStrategyProvider : AgentRunStrategyProvider {
    @OptIn(ExperimentalAtomicApi::class)
    override fun build(
        project: Project,
        executor: PromptExecutor,
        pendingMessageQueue: ArrayDeque<MessageWithContext>,
        historyCompressionConfig: HistoryCompressionConfig,
        events: AgentEvents,
        sessionId: String,
        provider: ServiceType,
        stream: Boolean
    ): AIAgentGraphStrategy<MessageWithContext, String> =
        strategy<MessageWithContext, String>("single_run") {
            val planCreated = AtomicBoolean(false)
            val nodeCallLLM by node<MessageWithContext, List<Message.Response>>(
                SINGLE_RUN_NODE_CALL_LLM
            ) { message ->
                llm.writeSession {
                    val initialPromptText = buildUserMessageText(project, message)

                    appendPrompt { user(initialPromptText) }

                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream
                    )
                }
            }

            val nodeExecuteTool by nodeExecuteMultipleTools(parallelTools = true)

            val nodeSendToolResult by node<List<ReceivedToolResult>, List<Message.Response>>("send_tool_results") { results ->
                llm.writeSession {
                    appendPrompt {
                        results.forEach { tool { result(it) } }
                    }

                    val messages = prompt.messages
                    val toolCallMessages = messages.count { it is Message.Tool.Call }
                    val todoWriteToolUsed = messages.any { msg ->
                        msg is Message.Tool.Call && msg.tool == "TodoWrite"
                    }

                    if (!planCreated.load() && toolCallMessages >= 3 && !todoWriteToolUsed) {
                        appendPrompt {
                            user("It seems that you haven't created a todo list yet. If the task on hand requires multiple steps then create a todo list to track your changes.")
                        }
                        planCreated.store(true)
                    }

                    if (pendingMessageQueue.isNotEmpty()) {
                        pendingMessageQueue.forEach {
                            appendPrompt { user(buildUserMessageText(project, it)) }
                        }
                        events.onQueuedMessagesResolved()
                        pendingMessageQueue.clear()
                    }

                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream
                    )
                }
            }
            val nodeShowCompressionLoading by node<List<ReceivedToolResult>, List<ReceivedToolResult>>(
                "show_compression_loading"
            ) {
                events.onHistoryCompressionStateChanged(true)
                it
            }
            val nodeCompressHistory by nodeLLMCompressHistory<List<ReceivedToolResult>>(strategy = historyCompressionConfig.compressionStrategy)
            val nodeResetCompressionLoading by node<List<ReceivedToolResult>, List<ReceivedToolResult>>(
                "reset_compression_loading"
            ) {
                events.onHistoryCompressionStateChanged(false)
                it
            }
            val nodeSendCompressedHistory by node<List<ReceivedToolResult>, List<Message.Response>>(
                "send_compressed_history"
            ) {
                llm.writeSession {
                    // Compression drops old reasoning and may leave tool calls without results;
                    // DeepSeek rejects such a history with 400.
                    sanitizeHistoryAfterCompression()
                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream
                    )
                }
            }

            edge(nodeStart forwardTo nodeCallLLM)
            edge(nodeCallLLM forwardTo nodeExecuteTool onMultipleToolCalls { true })
            edge(nodeCallLLM forwardTo nodeFinish onSingleAssistantResponse { true })
            edge(nodeExecuteTool forwardTo nodeSendToolResult onCondition {
                llm.readSession {
                    !historyCompressionConfig.isLimitExceeded(prompt, tokenizer())
                }
            })
            edge(nodeExecuteTool forwardTo nodeShowCompressionLoading onCondition {
                llm.readSession {
                    historyCompressionConfig.isLimitExceeded(prompt, tokenizer())
                }
            })
            edge(nodeShowCompressionLoading forwardTo nodeCompressHistory)
            edge(nodeCompressHistory forwardTo nodeResetCompressionLoading)
            edge(nodeResetCompressionLoading forwardTo nodeSendCompressedHistory)
            edge(nodeSendToolResult forwardTo nodeFinish onSingleAssistantResponse { true })
            edge(nodeSendToolResult forwardTo nodeExecuteTool onMultipleToolCalls { true })
            edge(nodeSendCompressedHistory forwardTo nodeFinish onSingleAssistantResponse { true })
            edge(nodeSendCompressedHistory forwardTo nodeExecuteTool onMultipleToolCalls { true })
        }
}

private suspend fun AIAgentLLMWriteSession.requestResponses(
    stream: Boolean,
    executor: PromptExecutor,
    config: AIAgentConfig,
    appendResponse: (Message.Response) -> Unit
): List<Message.Response> {
    val responses = if (stream) {
        val streamFrames = mutableListOf<StreamFrame>()
        requestLLMStreaming().collect { streamFrames.add(it) }
        streamFrames
            .toMessageResponses()
            .map {
                if (it is Message.Tool.Call) {
                    val normalizedArgs = normalizeToolArgumentsJson(it.content) ?: "{}"
                    if (normalizedArgs == it.content) {
                        it
                    } else {
                        it.copy(parts = listOf(it.parts[0].copy(text = normalizedArgs)))
                    }
                } else {
                    it
                }
            }
    } else {
        val preparedPrompt = config.missingToolsConversionStrategy.convertPrompt(prompt, tools)
        executor.execute(preparedPrompt, model, tools)
    }
    appendableResponses(responses, model.provider).forEach(appendResponse)
    return responses
}

private suspend fun AIAgentLLMWriteSession.requestAndPublish(
    executor: PromptExecutor,
    config: AIAgentConfig,
    tokenizer: PromptTokenizer,
    events: AgentEvents,
    sessionId: String,
    provider: ServiceType,
    stream: Boolean
): List<Message.Response> {
    val response = requestResponses(stream, executor, config) { appendPrompt { message(it) } }
    publishUsageAndCredits(prompt, tokenizer, events, sessionId, provider, response)
    return response
}

internal fun appendableResponses(
    responses: List<Message.Response>,
    provider: LLMProvider
): List<Message.Response> {
    val sortedResponses = responses
        .sortedBy { if (it is Message.Assistant) 0 else 1 }
        .filterNot { response ->
            response is Message.Assistant &&
                    response.hasOnlyTextContent() &&
                    response.content.isBlank()
        }

    if (provider == LLMProvider.Google) {
        return if (sortedResponses.any { it is Message.Tool.Call }) {
            sortedResponses.filterNot { it is Message.Assistant }
        } else {
            sortedResponses
        }
    }

    // DeepSeek (and other reasoning-capable providers exposed through the custom OpenAI
    // client) require the reasoning_content of previous turns to be passed back verbatim
    // in the tool-call loop. Dropping it here would produce a 400 on the next request.
    if (provider == CustomOpenAILLMClient.CustomOpenAI || provider == LLMProvider.DeepSeek) {
        return sortedResponses
    }

    val nonReasoningResponses = sortedResponses.filterNot { it is Message.Reasoning }
    if (nonReasoningResponses.isNotEmpty()) {
        return nonReasoningResponses
    }

    // Keep reasoning when it is the only non-empty model output.
    return sortedResponses
        .filterIsInstance<Message.Reasoning>()
        .filter { it.content.isNotBlank() }
        .ifEmpty { nonReasoningResponses }
}

internal fun extractAssistantOutput(responses: List<Message.Response>): String {
    val assistantText = responses
        .filterIsInstance<Message.Assistant>()
        .map { it.content.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .trim()
    if (assistantText.isNotEmpty()) {
        return assistantText
    }

    val reasoningText = responses
        .filterIsInstance<Message.Reasoning>()
        .map { it.content.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .trim()
    return if (reasoningText.isNotEmpty()) "<think>$reasoningText</think>" else ""
}

private fun publishUsageAndCredits(
    prompt: Prompt,
    tokenizer: PromptTokenizer,
    events: AgentEvents,
    sessionId: String,
    provider: ServiceType,
    responses: List<Message.Response>,
) {
    val cacheUsage = responses.firstNotNullOfOrNull { it.metaInfo.promptCacheUsage() }
    if (cacheUsage != null) {
        logger.debug {
            "Prompt cache usage: provider=$provider " +
                "read=${cacheUsage.cacheReadTokens} write=${cacheUsage.cacheCreationTokens} " +
                "cached=${cacheUsage.cachedInputTokens}"
        }
    }
    events.onUsageAvailable(
        AgentUsageEvent(
            usedTokens = promptTokenCount(prompt, tokenizer, responses).toLong(),
            cachedInputTokens = cacheUsage?.cachedInputTokens,
            cacheCreationTokens = cacheUsage?.cacheCreationTokens,
            cacheReadTokens = cacheUsage?.cacheReadTokens,
        )
    )
    publishCreditsIfAvailable(sessionId, provider, responses, events)
}

private fun promptTokenCount(
    prompt: Prompt,
    tokenizer: PromptTokenizer,
    responses: List<Message.Response>
): Int {
    val reportedInputCount = responses.firstNotNullOfOrNull { response ->
        response.metaInfo.inputTokensCount?.takeIf { it > 0 }
            ?: response.metaInfo.totalTokensCount?.takeIf { it > 0 }
    }
    if (reportedInputCount != null) {
        return reportedInputCount
    }
    return if (prompt.latestTokenUsage == 0) {
        tokenizer.tokenCountFor(prompt)
    } else {
        prompt.latestTokenUsage
    }
}

private fun buildUserMessageText(project: Project, message: MessageWithContext): String {
    if (message.tags.isEmpty()) return message.text
    val context = buildTagContext(project, message.tags)
    return if (context.isNotBlank()) "$context\n\n${message.text}" else message.text
}

private fun buildTagContext(project: Project, tags: List<TagDetails>): String {
    val contextBuilder = StringBuilder()
    val tempMessage = ChatMessage("")
    tags.forEach { tagDetails ->
        val processor = TagProcessorFactory.getProcessor(project, tagDetails)
        processor.process(tempMessage, contextBuilder)
    }

    val fileContext = buildReferencedFilesContext(tempMessage.referencedFilePaths.orEmpty())
    val tagText = contextBuilder.toString().trim()
    return buildString {
        var hasContent = false
        if (tagText.isNotBlank()) {
            append(tagText)
            hasContent = true
        }
        if (fileContext.isNotBlank()) {
            if (hasContent) {
                append("\n\n")
            }
            append(fileContext)
        }
    }.trim()
}

private fun buildReferencedFilesContext(referencedFilePaths: List<String>): String {
    if (referencedFilePaths.isEmpty()) return ""
    val referencedFiles = referencedFilePaths
        .asSequence()
        .mapNotNull { path -> FileUtil.resolveVirtualFile(path) }
        .filter { file -> file.isValid && !file.isDirectory }
        .distinctBy { it.path }
        .mapNotNull { file -> runCatching { ReferencedFile.from(file) }.getOrNull() }
        .toList()
    if (referencedFiles.isEmpty()) return ""
    return CompletionRequestUtil.buildContextBlock(referencedFiles, null)
}

private fun publishCreditsIfAvailable(
    sessionId: String,
    provider: ServiceType,
    responses: List<Message.Response>,
    events: AgentEvents,
) {
    if (provider != ServiceType.PROXYAI) return
    val credits = extractCreditsSnapshot(responses) ?: return
    val event = AgentCreditsEvent(
        sessionId = sessionId,
        remaining = credits.remaining,
        monthlyRemaining = credits.monthlyRemaining,
        consumed = credits.total
    )
    events.onCreditsAvailable(event)
}

@EdgeTransformationDslMarker
private infix fun <IncomingOutput, OutgoingInput> AIAgentEdgeBuilderIntermediate<IncomingOutput, List<Message.Response>, OutgoingInput>.onSingleAssistantResponse(
    block: suspend (String) -> Boolean
): AIAgentEdgeBuilderIntermediate<IncomingOutput, String, OutgoingInput> {
    return onIsInstance(List::class)
        .transformed { response ->
            val modelResponses = response.filterIsInstance<Message.Response>()
            when {
                modelResponses.any { it is Message.Tool.Call } -> null
                else -> extractAssistantOutput(modelResponses)
            }
        }
        .onCondition { it != null }
        .transformed { it!! }
        .onCondition { message -> block(message) }
}
