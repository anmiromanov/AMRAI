package com.amrai.agent

import ai.koog.agents.core.agent.AIAgentService
import ai.koog.agents.core.agent.GraphAIAgentService
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.chatMemory.feature.ChatMemory
import ai.koog.agents.features.eventHandler.feature.handleEvents
import ai.koog.agents.features.tokenizer.feature.MessageTokenizer
import ai.koog.agents.features.tracing.feature.Tracing
import ai.koog.agents.features.tracing.writer.TraceFeatureMessageLogWriter
import ai.koog.agents.snapshot.feature.Persistence
import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.tokenizer.Tokenizer
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.EncodingManager
import com.amrai.agent.clients.shouldStream
import com.amrai.agent.strategy.CODE_AGENT_COMPRESSION
import com.amrai.agent.strategy.HistoryCompressionConfig
import com.amrai.agent.strategy.SingleRunStrategyProvider
import com.amrai.agent.strategy.buildHistoryTooBigPredicate
import com.amrai.agent.tools.McpAgentToolMarker
import com.amrai.settings.configuration.AgentConfigurationDefaults
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.hooks.HookEventType
import com.amrai.settings.hooks.HookManager
import com.amrai.settings.models.ModelSelection
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.CustomServicesSettings
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalType
import com.amrai.util.ReasoningFrameTextAdapter
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Paths
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

data class ToolError(val message: String)

object ProxyAIAgent {

    private const val INSTRUCTION_FILE_NAME = "PROXYAI.md"

    internal fun resolveMaxAgentIterations(): Int {
        return runCatching {
            ConfigurationSettings.getState().getNormalizedMaxAgentIterations()
        }.getOrDefault(AgentConfigurationDefaults.DEFAULT_MAX_AGENT_ITERATIONS)
    }

    private val logger = KotlinLogging.logger { }

    internal fun loadProjectInstructions(projectPath: String?): String? {
        if (projectPath == null) return null
        val projectRoot = Paths.get(projectPath)
        if (!Files.exists(projectRoot)) return null

        val proxyAiFile = projectRoot.resolve(INSTRUCTION_FILE_NAME)
        if (Files.exists(proxyAiFile) && Files.isRegularFile(proxyAiFile)) {
            try {
                val content = Files.readString(proxyAiFile).trim()
                if (content.isNotEmpty()) {
                    return content
                }
            } catch (_: Exception) {
                logger.warn { "Couldn't read $INSTRUCTION_FILE_NAME" }
            }
        }

        return null
    }

    internal fun createService(
        project: Project,
        checkpointStorage: JVMFilePersistenceStorageProvider,
        provider: ServiceType,
        events: AgentEvents,
        sessionId: String,
        pendingMessages: ConcurrentHashMap<String, ArrayDeque<MessageWithContext>>,
        pendingRunContinuations: ConcurrentHashMap<String, PendingRunContinuation>,
    ): GraphAIAgentService<MessageWithContext, String> {
        val modelSelection =
            service<ModelSettings>().getModelSelectionForFeature(FeatureType.AGENT)
        val stream = shouldStreamAgentToolLoop(provider)
        val projectInstructions = loadProjectInstructions(project.basePath)
        val pendingMessageQueue = pendingMessages.getOrPut(sessionId) { ArrayDeque() }
        val hookManager = HookManager(project)
        val agentModel = service<ModelSettings>().getAgentModel()
        val executor = AgentFactory.createExecutor(provider, events)
        val toolRegistry = createToolRegistry(
            project = project,
            events = events,
            sessionId = sessionId,
            parentModelSelection = modelSelection,
            hookManager = hookManager
        )
        return AIAgentService<MessageWithContext, String>(
            promptExecutor = executor,
            strategy = SingleRunStrategyProvider().build(
                project,
                executor,
                pendingMessageQueue,
                HistoryCompressionConfig(
                    isLimitExceeded = buildHistoryTooBigPredicate(computeAvailableInput(agentModel)),
                    compressionStrategy = CODE_AGENT_COMPRESSION
                ),
                events,
                sessionId,
                provider,
                stream
            ),
            agentConfig = AIAgentConfig(
                prompt = prompt("proxyai-agent") {
                    system(AgentSystemPrompts.createSystemPrompt(project, provider, modelSelection))

                    projectInstructions?.let {
                        message(
                            Message.User(
                                content = it,
                                metaInfo = RequestMetaInfo(
                                    Clock.System.now(),
                                    JsonObject(buildMap<String, JsonPrimitive> {
                                        put("cacheable", JsonPrimitive(true))
                                    })
                                )
                            )
                        )
                    }
                },
                model = agentModel,
                maxAgentIterations = resolveMaxAgentIterations(),
                serializer = koogJsonSerializer
            ),
            toolRegistry = toolRegistry
        ) {
            if (ConfigurationSettings.getState().debugModeEnabled) {
                install(Tracing) {
                    addMessageProcessor(TraceFeatureMessageLogWriter(logger))
                }
            }
            install(Persistence) {
                storage = checkpointStorage
                enableAutomaticPersistence = true
            }
            install(ChatMemory) {
                chatHistoryProvider = ai.koog.agents.chatMemory.feature.InMemoryChatHistoryProvider()
            }
            install(PendingRunContinuationFeature) {
                this.sessionId = sessionId
                this.pendingContinuations = pendingRunContinuations
            }
            install(MessageTokenizer) {
                tokenizer = object : Tokenizer {
                    override fun countTokens(text: String): Int =
                        EncodingManager.getInstance().countTokens(text)
                }
                enableCaching = false
            }

            handleEvents {
                val toolCallToUiId: Map<String, String> = mutableMapOf()
                val anonymousToolIds: ArrayDeque<String> = ArrayDeque()
                val frameAdapter = ReasoningFrameTextAdapter()
                var streamedReasoningForCurrentNode = false

                onLLMStreamingFrameReceived { ctx ->
                    if (!stream) return@onLLMStreamingFrameReceived

                    val frameType = ctx.streamFrame::class.simpleName
                        ?: ctx.streamFrame::class.qualifiedName
                        ?: "unknown"
                    val chunks = frameAdapter.consume(ctx.streamFrame)
                    if (frameType.contains("Reasoning") && chunks.isNotEmpty()) {
                        streamedReasoningForCurrentNode = true
                    }

                    chunks.forEach { chunk ->
                        if (chunk.isNotEmpty()) {
                            events.onTextReceived(chunk)
                        }
                    }
                }

                onNodeExecutionCompleted { ctx ->
                    val output = (ctx.output as? List<*>) ?: emptyList<Any?>()
                    if (stream) {
                        if (!streamedReasoningForCurrentNode) {
                            output.forEach { msg ->
                                (msg as? Message.Reasoning)?.let {
                                    if (it.content.isNotBlank()) {
                                        events.onThinkingReceived(it.content)
                                    }
                                }
                            }
                        }
                        streamedReasoningForCurrentNode = false
                        return@onNodeExecutionCompleted
                    }

                    output.forEach { msg ->
                        (msg as? Message.Assistant)?.let {
                            events.onTextReceived(it.content)
                        }
                        (msg as? Message.Reasoning)?.let {
                            if (it.content.isNotBlank()) {
                                events.onThinkingReceived(it.content)
                            }
                        }
                    }
                }

                onNodeExecutionFailed { ctx ->
                    logger.error(ctx.throwable) { "Node execution failed: $ctx" }
                }

                onToolCallStarting { ctx ->
                    val tool = toolRegistry.getToolOrNull(ctx.toolName)
                    if (tool == null) {
                        logger.warn { "Ignoring undefined tool call: ${ctx.toolName}" }
                        return@onToolCallStarting
                    }

                    val id = ctx.toolCallId ?: UUID.randomUUID().toString()
                    if (ctx.toolCallId == null) {
                        anonymousToolIds.addLast(id)
                    }
                    val decodedArgs =
                        ToolSpecs.decodeArgsOrNull(ctx.toolName, ctx.toolArgs)
                            ?: runCatching {
                                tool.decodeArgs(ctx.toolArgs, koogJsonSerializer)
                            }.getOrElse { ctx.toolArgs }
                    val uiArgs = if (tool is McpAgentToolMarker && decodedArgs is JsonObject) {
                        tool.toDisplayArgs(decodedArgs)
                    } else {
                        decodedArgs
                    }
                    events.onToolStarting(id, ctx.toolName, uiArgs)
                    ToolRunContext.register(sessionId, id)
                }

                onToolCallCompleted { ctx ->
                    val tool = toolRegistry.getToolOrNull(ctx.toolName)
                    if (tool == null) {
                        logger.warn { "Ignoring undefined tool completion: ${ctx.toolName}" }
                        return@onToolCallCompleted
                    }

                    val toolResult = ctx.toolResult
                    if (toolResult == null) {
                        logger.warn { "Ignoring undefined tool result: $toolResult" }
                        return@onToolCallCompleted
                    }

                    val uiId = when {
                        ctx.toolCallId != null -> toolCallToUiId[ctx.toolCallId] ?: ctx.toolCallId
                        anonymousToolIds.isNotEmpty() -> anonymousToolIds.removeFirst()
                        else -> null
                    }
                    val result = ToolSpecs.decodeResultOrNull(
                        ctx.toolName,
                        toolResult
                    )
                        ?: runCatching {
                            tool.decodeResult(toolResult, koogJsonSerializer)
                        }.getOrElse { toolResult }
                    events.onToolCompleted(uiId, ctx.toolName, result)
                }

                onAgentCompleted { context ->
                    hookManager.executeHooksForEvent(
                        HookEventType.STOP,
                        mapOf(
                            "status" to "completed",
                            "agent_id" to context.agentId
                        ),
                        sessionId = sessionId
                    )
                    events.onAgentCompleted(context.agentId)
                }

                onAgentExecutionFailed {
                    val isCancellationError =
                        generateSequence(it.throwable as Throwable?) { cause -> cause.cause }
                            .take(10)
                            .any { cause ->
                                cause is CancellationException && cause !is TimeoutCancellationException
                            }
                    if (isCancellationError) {
                        logger.debug { "Agent execution cancelled: $it" }
                        return@onAgentExecutionFailed
                    }

                    logger.error(it.throwable) { "Agent execution failed: $it" }
                    hookManager.executeHooksForEvent(
                        HookEventType.STOP,
                        mapOf(
                            "status" to "error",
                            "agent_id" to it.agentId,
                            "error" to (it.throwable.message ?: "Unknown error")
                        ),
                        sessionId = sessionId
                    )
                    events.onAgentException(provider, it.throwable)
                }
            }
        }
    }

    private fun shouldStreamAgentToolLoop(provider: ServiceType): Boolean {
        return when (provider) {
            ServiceType.CUSTOM_OPENAI -> {
                val selectedModel =
                    service<ModelSettings>().getModelSelectionForFeature(FeatureType.AGENT)
                val selectedServiceId = selectedModel.serviceId
                val selectedService = service<CustomServicesSettings>().state.services
                    .firstOrNull { it.id == selectedServiceId }
                selectedService?.chatCompletionSettings?.shouldStream() == true
            }

            ServiceType.OLLAMA,
            ServiceType.GOOGLE -> false

            else -> true
        }
    }

    private fun createToolRegistry(
        project: Project,
        events: AgentEvents,
        sessionId: String,
        parentModelSelection: ModelSelection,
        hookManager: HookManager
    ): ToolRegistry = BuiltInToolRegistry.createMainAgentRegistry(
        project = project,
        events = events,
        sessionId = sessionId,
        parentModelSelection = parentModelSelection,
        hookManager = hookManager,
        standardApproval = approvalHandler(events),
        writeApproval = writeApprovalHandler(events),
        genericApproval = genericApprovalHandler(events)
    )

    private fun approvalHandler(events: AgentEvents): suspend (String, String) -> Boolean =
        approvalHandler(events, ToolSpecs::approvalTypeFor)

    private fun writeApprovalHandler(events: AgentEvents): suspend (String, String) -> Boolean =
        approvalHandler(events) { name ->
            if (name.equals("Write", ignoreCase = true)) {
                ToolApprovalType.WRITE
            } else {
                ToolApprovalType.GENERIC
            }
        }

    private fun genericApprovalHandler(events: AgentEvents): suspend (String, String) -> Boolean =
        approvalHandler(events) { ToolApprovalType.GENERIC }

    private fun approvalHandler(
        events: AgentEvents,
        approvalType: (String) -> ToolApprovalType
    ): suspend (String, String) -> Boolean {
        return { name, details ->
            safeApprove(
                events = events,
                request = ToolApprovalRequest(
                    approvalType(name),
                    "Allow $name?",
                    details
                ),
                fallback = false
            )
        }
    }

    private suspend fun safeApprove(
        events: AgentEvents,
        request: ToolApprovalRequest,
        fallback: Boolean
    ): Boolean {
        return try {
            events.approveToolCall(request)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            fallback
        }
    }

    private fun computeAvailableInput(model: LLModel): Long {
        val contextLength = model.contextLength ?: 128_000L
        val outputLength = model.maxOutputTokens ?: 0L
        return (contextLength - outputLength).coerceAtLeast(1L)
    }
}
