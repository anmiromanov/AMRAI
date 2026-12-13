package com.amrai.agent.strategy

import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.context.AIAgentGraphContextBase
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
import ai.koog.prompt.llm.LLModel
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
import com.amrai.agent.tools.ReadTool
import com.amrai.completions.CompletionRequestUtil
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.agent.HistoricalRollbackCompatibility
import com.amrai.toolwindow.agent.AgentCreditsEvent
import com.amrai.ui.textarea.TagProcessorFactory
import com.amrai.ui.textarea.header.tag.SkillTagDetails
import com.amrai.ui.textarea.header.tag.TagDetails
import com.amrai.util.file.FileUtil
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.*
import java.util.concurrent.atomic.AtomicReference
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
    val compressionStrategy: HistoryCompressionStrategy,
    val budgetPlanner: TokenBudgetPlanner? = null,
    val compressionModel: LLModel? = null,
)

internal const val SINGLE_RUN_NODE_CALL_LLM = "call_llm"

private val NO_BUDGET_PLAN = BudgetPlan(BudgetAction.NONE, "preflight disabled")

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
            val planner = historyCompressionConfig.budgetPlanner
            val preflightPlan = AtomicReference(NO_BUDGET_PLAN)
            val toolPlan = AtomicReference(NO_BUDGET_PLAN)
            val compressedThisRun = AtomicBoolean(false)

            fun publishContextUsage(used: Long) {
                if (planner == null) return
                events.onContextUsageUpdated(used, planner.limit, compressedThisRun.load())
            }

            // Every LLM request passes through a budget decision first; both decisions are linear
            // edges, so a single request can be compressed at most once.
            val nodeCheckBudget by node<MessageWithContext, MessageWithContext>("check_budget") { message ->
                compressedThisRun.store(false)
                val used = if (planner == null) {
                    0L
                } else {
                    llm.readSession {
                        val promptTokenizer = tokenizer()
                        prompt.estimatedTokens(promptTokenizer) +
                            promptTokenizer.estimateTokens(
                                buildUserMessageText(project, message, prompt.messages)
                            )
                    }
                }
                val plan = planner?.plan(used) ?: NO_BUDGET_PLAN
                preflightPlan.set(plan)
                if (plan.action != BudgetAction.NONE) {
                    logger.info { "Preflight budget: used=$used limit=${planner?.limit} action=${plan.action} (${plan.reason})" }
                }
                publishContextUsage(used)
                message
            }

            val nodeCallLLM by node<MessageWithContext, List<Message.Response>>(
                SINGLE_RUN_NODE_CALL_LLM
            ) { message ->
                llm.writeSession {
                    val userText = buildUserMessageText(project, message, prompt.messages)
                    appendPrompt { user(userText) }

                    enforceToolPairInvariant()
                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream,
                        budgetPlanner = planner,
                        compressed = compressedThisRun.load()
                    )
                }
            }

            val nodeExecuteTool by nodeExecuteMultipleTools(parallelTools = true)

            val nodeCheckBudgetAfterTool by node<List<ReceivedToolResult>, List<ReceivedToolResult>>(
                "check_budget_after_tool"
            ) { results ->
                compressedThisRun.store(false)
                val promptTokenizer = tokenizer()
                val budgeted = planner?.let {
                    truncateToolResults(results, it.toolResultBudget, promptTokenizer)
                } ?: results
                val used = llm.readSession { prompt.estimatedTokens(promptTokenizer) } +
                    budgeted.sumOf { promptTokenizer.tokenCountFor(it.toMessage()).toLong() }
                val plan = planner?.plan(used) ?: NO_BUDGET_PLAN
                toolPlan.set(plan)
                if (plan.action != BudgetAction.NONE) {
                    logger.info { "Tool-loop preflight: used=$used limit=${planner?.limit} action=${plan.action} (${plan.reason})" }
                }
                publishContextUsage(used)
                budgeted
            }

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
                        // Each queued message sees the prompt updated by the previous one so repeated
                        // file attachments dedupe against earlier queued messages too.
                        pendingMessageQueue.forEach {
                            val queuedText = buildUserMessageText(project, it, prompt.messages)
                            appendPrompt { user(queuedText) }
                        }
                        events.onQueuedMessagesResolved()
                        pendingMessageQueue.clear()
                    }

                    enforceToolPairInvariant()
                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream,
                        budgetPlanner = planner,
                        compressed = compressedThisRun.load()
                    )
                }
            }
            val nodeShowCompressionLoading by node<List<ReceivedToolResult>, List<ReceivedToolResult>>(
                "show_compression_loading"
            ) { results ->
                events.onHistoryCompressionStateChanged(true)
                // Append the results before compressing so the tool-call/result pairs stay intact.
                llm.writeSession {
                    appendPrompt { results.forEach { tool { result(it) } } }
                }
                results
            }
            val nodeCompressHistory by node<List<ReceivedToolResult>, List<ReceivedToolResult>>(
                "compress_history"
            ) { input ->
                compressedThisRun.store(true)
                planner?.let {
                    compressHistoryWithFallback(historyCompressionConfig, it)
                }
                input
            }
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
                    enforceToolPairInvariant()
                    requestAndPublish(
                        executor,
                        config,
                        tokenizer(),
                        events,
                        sessionId,
                        provider,
                        stream,
                        budgetPlanner = planner,
                        compressed = compressedThisRun.load()
                    )
                }
            }

            val nodeShowCompressionLoadingBeforeCall by node<MessageWithContext, MessageWithContext>(
                "show_compression_loading_before_call"
            ) { input ->
                events.onHistoryCompressionStateChanged(true)
                input
            }
            val nodeCompressHistoryBeforeCall by node<MessageWithContext, MessageWithContext>(
                "compress_history_before_call"
            ) { input ->
                compressedThisRun.store(true)
                planner?.let {
                    compressHistoryWithFallback(historyCompressionConfig, it)
                }
                input
            }
            val nodeResetCompressionLoadingBeforeCall by node<MessageWithContext, MessageWithContext>(
                "reset_compression_loading_before_call"
            ) { input ->
                events.onHistoryCompressionStateChanged(false)
                input
            }

            edge(nodeStart forwardTo nodeCheckBudget)
            edge(nodeCheckBudget forwardTo nodeCallLLM onCondition {
                preflightPlan.get().action == BudgetAction.NONE
            })
            edge(nodeCheckBudget forwardTo nodeShowCompressionLoadingBeforeCall onCondition {
                preflightPlan.get().action != BudgetAction.NONE
            })
            edge(nodeShowCompressionLoadingBeforeCall forwardTo nodeCompressHistoryBeforeCall)
            edge(nodeCompressHistoryBeforeCall forwardTo nodeResetCompressionLoadingBeforeCall)
            edge(nodeResetCompressionLoadingBeforeCall forwardTo nodeCallLLM)
            edge(nodeCallLLM forwardTo nodeExecuteTool onMultipleToolCalls { true })
            edge(nodeCallLLM forwardTo nodeFinish onSingleAssistantResponse { true })
            edge(nodeExecuteTool forwardTo nodeCheckBudgetAfterTool)
            edge(nodeCheckBudgetAfterTool forwardTo nodeSendToolResult onCondition {
                toolPlan.get().action == BudgetAction.NONE
            })
            edge(nodeCheckBudgetAfterTool forwardTo nodeShowCompressionLoading onCondition {
                toolPlan.get().action != BudgetAction.NONE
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

/**
 * Compresses the history, falling back to a prefix-preserving TRIM when compression throws or does
 * not reduce the prompt below the hard limit.
 */
private suspend fun AIAgentGraphContextBase.compressHistoryWithFallback(
    config: HistoryCompressionConfig,
    planner: TokenBudgetPlanner,
) {
    var compressed = false
    try {
        llm.writeSession {
            val agentModel = model
            // Summarize on the cheap model, then hand the loop back to the agent model.
            config.compressionModel?.let { changeModel(it) }
            try {
                replaceHistoryWithTLDR(config.compressionStrategy, preserveMemory = true)
            } finally {
                if (config.compressionModel != null) changeModel(agentModel)
            }
        }
        compressed = true
    } catch (t: kotlinx.coroutines.CancellationException) {
        throw t
    } catch (t: Throwable) {
        logger.warn(t) { "History compression failed, falling back to TRIM" }
    }
    if (!compressed || isOverBudget(planner)) {
        trimHistory(planner)
    }
    llm.writeSession { sanitizeHistoryAfterCompression() }
}

// After compression the previous provider usage is stale, so measure the prompt itself.
private suspend fun AIAgentGraphContextBase.isOverBudget(planner: TokenBudgetPlanner): Boolean =
    llm.readSession { tokenizer().tokenCountFor(prompt).toLong() >= planner.effectiveLimit }

private suspend fun AIAgentGraphContextBase.trimHistory(planner: TokenBudgetPlanner) {
    llm.writeSession {
        val promptTokenizer = tokenizer()
        rewritePrompt { current ->
            current.withMessages { messages ->
                trimHistoryToBudget(messages, planner.trimTarget.toInt()) { candidate ->
                    promptTokenizer.tokenCountFor(current.withMessages { candidate })
                }
            }
        }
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
    stream: Boolean,
    budgetPlanner: TokenBudgetPlanner? = null,
    compressed: Boolean = false,
): List<Message.Response> {
    val response = requestResponses(stream, executor, config) { appendPrompt { message(it) } }
    publishUsageAndCredits(prompt, tokenizer, events, sessionId, provider, response)
    if (budgetPlanner != null) {
        val used = promptTokenCount(prompt, tokenizer, response).toLong()
        events.onContextUsageUpdated(used, budgetPlanner.limit, compressed)
    }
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

private fun buildUserMessageText(
    project: Project,
    message: MessageWithContext,
    history: List<Message>
): String {
    if (message.tags.isEmpty()) return message.text
    val context = buildTagContext(project, message.tags, history)
    return if (context.isNotBlank()) "$context\n\n${message.text}" else message.text
}

private fun buildTagContext(project: Project, tags: List<TagDetails>, history: List<Message>): String {
    val contextBuilder = StringBuilder()
    val tempMessage = ChatMessage("")
    tags.forEach { tagDetails ->
        val processor = TagProcessorFactory.getProcessor(project, tagDetails)
        processor.process(tempMessage, contextBuilder)
    }

    val fileContext = buildReferencedFilesContext(tempMessage.referencedFilePaths.orEmpty(), history)
    val tagText = listOf(contextBuilder.toString().trim(), buildSkillInstruction(tags))
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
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

internal fun buildSkillInstruction(tags: List<TagDetails>): String {
    val skills = tags.filterIsInstance<SkillTagDetails>().filter { it.selected }
    if (skills.isEmpty()) return ""
    return buildString {
        appendLine("# Selected skills")
        appendLine(
            "The user attached these skills to this request. Before doing the task, invoke the " +
                    "LoadSkill tool for each one and follow its instructions."
        )
        skills.forEach { appendLine("- ${it.skill.name} (${it.skill.title}): ${it.skill.description}") }
    }.trim()
}

internal fun buildReferencedFilesContext(
    referencedFilePaths: List<String>,
    history: List<Message>
): String {
    if (referencedFilePaths.isEmpty()) return ""
    val referencedFiles = referencedFilePaths
        .asSequence()
        .mapNotNull { path -> FileUtil.resolveVirtualFile(path) }
        .filter { file -> file.isValid && !file.isDirectory }
        .distinctBy { it.path }
        .mapNotNull { file -> runCatching { ReferencedFile.from(file) }.getOrNull() }
        .toList()
    if (referencedFiles.isEmpty()) return ""

    // Dedup is derived from the live history, so trimming or compressing it naturally drops the
    // marker and the file is re-sent in full once its content is gone from the prompt.
    val (alreadyInContext, toInclude) = referencedFiles.partition { file ->
        isFileContentInHistory(history, file.fileContent(), file.filePath())
    }
    val includedContext = CompletionRequestUtil.buildContextBlock(toInclude, null)
    val reminders = alreadyInContext.joinToString("\n") { file ->
        "[File already in context: ${file.filePath()}]"
    }
    return listOf(includedContext, reminders)
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
}

/** True when the file at [filePath] with [content] already sits verbatim in [history]. */
internal fun isFileContentInHistory(
    history: List<Message>,
    content: String,
    filePath: String
): Boolean {
    if (content.isBlank()) return false
    val trimmed = content.trimEnd()
    // Exact match against the block emitted by CompletionRequestUtil.buildContextBlock, so a
    // shorter edited file (a prefix of the old content) is not mistaken for an unchanged one.
    val attachmentBlock = "```${FileUtil.getFileExtension(filePath)}:$filePath\n$content\n```"
    return history.any { message ->
        when {
            // Full Read results are line-numbered; compare the de-numbered body. The exact body
            // match is specific enough that a path lookup is unnecessary here.
            message is Message.Tool.Result && message.tool == ReadTool.NAME ->
                HistoricalRollbackCompatibility.decodeReadToolResultContent(message.content)
                    ?.trimEnd() == trimmed
            else -> message.content.contains(attachmentBlock)
        }
    }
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
