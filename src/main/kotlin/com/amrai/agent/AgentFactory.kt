package com.amrai.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.GraphAIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.session.AIAgentLLMWriteSession
import ai.koog.agents.core.dsl.builder.node
import ai.koog.agents.core.dsl.builder.strategy
import ai.koog.agents.core.dsl.extension.nodeExecuteMultipleTools
import ai.koog.agents.core.dsl.extension.onMultipleAssistantMessages
import ai.koog.agents.core.dsl.extension.onMultipleToolCalls
import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.agents.core.environment.result
import ai.koog.agents.core.feature.handler.tool.ToolCallCompletedContext
import ai.koog.agents.core.feature.handler.tool.ToolCallStartingContext
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.eventHandler.feature.handleEvents
import ai.koog.agents.features.tokenizer.feature.MessageTokenizer
import ai.koog.agents.features.tokenizer.feature.tokenizer
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.anthropic.AnthropicParams
import ai.koog.prompt.executor.clients.anthropic.models.AnthropicThinking
import ai.koog.prompt.executor.clients.openai.OpenAIResponsesParams
import ai.koog.prompt.executor.clients.openai.models.ReasoningConfig
import ai.koog.prompt.executor.clients.openai.models.ReasoningSummary
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.tokenizer.PromptTokenizer
import ai.koog.prompt.tokenizer.Tokenizer
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.EncodingManager
import com.amrai.agent.clients.CustomOpenAILLMClient
import com.amrai.agent.clients.RetryingPromptExecutor
import com.amrai.agent.credits.extractCreditsSnapshot
import com.amrai.agent.strategy.BudgetAction
import com.amrai.agent.strategy.DEFAULT_SOFT_LIMIT_RATIO
import com.amrai.agent.strategy.TokenBudgetPlanner
import com.amrai.agent.strategy.enforceToolPairInvariant
import com.amrai.agent.strategy.trimHistoryToBudget
import com.amrai.agent.strategy.truncateToolResults
import com.amrai.settings.configuration.AgentConfigurationDefaults
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.configuration.ReasoningEffortDefaults
import com.amrai.settings.configuration.resolveReasoningEffortLevel
import com.amrai.settings.configuration.supportsExplicitReasoning
import com.amrai.settings.hooks.HookManager
import com.amrai.settings.models.LLMClientFactory
import com.amrai.settings.models.ModelSelection
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.skills.SkillDiscoveryService
import com.amrai.settings.skills.SkillPromptFormatter
import com.amrai.toolwindow.agent.AgentCreditsEvent
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

object AgentFactory {

    internal fun resolveMaxAgentIterations(): Int {
        return runCatching {
            ConfigurationSettings.getState().getNormalizedMaxAgentIterations()
        }.getOrDefault(AgentConfigurationDefaults.DEFAULT_MAX_AGENT_ITERATIONS)
    }

    private const val ANTHROPIC_MIN_THINKING_BUDGET = 512
    private const val ANTHROPIC_DEFAULT_THINKING_BUDGET = 2_048

    fun createAgent(
        agentType: AgentType,
        provider: ServiceType,
        modelSelection: ModelSelection? = null,
        project: Project,
        sessionId: String,
        approveToolCall: (suspend (ToolApprovalRequest) -> Boolean)? = null,
        onAgentToolCallStarting: ((eventContext: ToolCallStartingContext) -> Unit)? = null,
        onAgentToolCallCompleted: ((eventContext: ToolCallCompletedContext) -> Unit)? = null,
        extraBehavior: String? = null,
        toolOverrides: Set<ToolName>? = null,
        onCreditsAvailable: ((AgentCreditsEvent) -> Unit)? = null,
        tokenCounter: AtomicLong? = null,
        events: AgentEvents? = null,
        hookManager: HookManager
    ): AIAgent<String, String> {
        val installHandler = buildUsageAwareInstallHandler(
            provider,
            sessionId,
            onAgentToolCallStarting,
            onAgentToolCallCompleted,
            onCreditsAvailable
        )
        val executor = createExecutor(provider, events, customServiceId = modelSelection?.serviceId)
        val agentModel = modelSelection?.llmModel ?: service<ModelSettings>().getAgentModel()
        return when (agentType) {
            AgentType.GENERAL_PURPOSE -> createGeneralPurposeAgent(
                project,
                sessionId,
                approveToolCall,
                installHandler,
                extraBehavior,
                toolOverrides,
                executor,
                agentModel,
                tokenCounter,
                hookManager
            )

            AgentType.EXPLORE -> createReadOnlyAgent(
                project = project,
                sessionId = sessionId,
                approveToolCall = approveToolCall,
                installFeatures = installHandler,
                toolOverrides = toolOverrides,
                executor = executor,
                agentModel = agentModel,
                tokenCounter = tokenCounter,
                hookManager = hookManager,
                promptName = "explore-agent",
                systemPrompt = exploreAgentPrompt(project, extraBehavior),
                defaultTools = (ToolName.readOnly + ToolName.BASH).toSet()
            )

            AgentType.PLAN -> createReadOnlyAgent(
                project = project,
                sessionId = sessionId,
                approveToolCall = approveToolCall,
                installFeatures = installHandler,
                toolOverrides = toolOverrides,
                executor = executor,
                agentModel = agentModel,
                tokenCounter = tokenCounter,
                hookManager = hookManager,
                promptName = "plan-agent",
                systemPrompt = planAgentPrompt(project, extraBehavior),
                defaultTools = ToolName.readOnly.toSet()
            )
        }
    }

    fun createManualAgent(
        provider: ServiceType,
        modelSelection: ModelSelection? = null,
        project: Project,
        sessionId: String,
        title: String,
        behavior: String,
        toolNames: Set<String>,
        approveToolCall: (suspend (ToolApprovalRequest) -> Boolean)? = null,
        onAgentToolCallStarting: ((eventContext: ToolCallStartingContext) -> Unit)? = null,
        onAgentToolCallCompleted: ((eventContext: ToolCallCompletedContext) -> Unit)? = null,
        onCreditsAvailable: ((AgentCreditsEvent) -> Unit)? = null,
        tokenCounter: AtomicLong? = null,
        hookManager: HookManager,
    ): AIAgent<String, String> {
        val installHandler = buildUsageAwareInstallHandler(
            provider,
            sessionId,
            onAgentToolCallStarting,
            onAgentToolCallCompleted,
            onCreditsAvailable
        )
        val executor = createExecutor(provider, customServiceId = modelSelection?.serviceId)
        val agentModel = modelSelection?.llmModel ?: service<ModelSettings>().getAgentModel()

        val selected = ToolName.parse(toolNames)
        val registry = createToolRegistry(
            project,
            sessionId,
            approveToolCall,
            selected,
            hookManager
        )

        return AIAgent.Companion(
            promptExecutor = executor,
            strategy = singleRunWithParallelAbility(executor, agentModel, tokenCounter),
            agentConfig = AIAgentConfig(
                prompt = prompt("manual-agent") {
                    system(
                        """
                        You are a user-defined subagent named "$title".

                        ${getEnvironmentInfo(project)}${behaviorSection(behavior)}${
                            skillsSection(
                                project
                            )
                        }
                        """.trimIndent()
                    )
                },
                model = agentModel,
                maxAgentIterations = resolveMaxAgentIterations(),
                serializer = koogJsonSerializer
            ),
            toolRegistry = registry,
            installFeatures = {
                installHandler()
                install(MessageTokenizer) {
                    tokenizer = object : Tokenizer {
                        override fun countTokens(text: String): Int =
                            EncodingManager.getInstance().countTokens(text)
                    }
                    enableCaching = true
                }
            }
        )
    }

    fun createExecutor(
        provider: ServiceType,
        events: AgentEvents? = null,
        featureType: FeatureType = FeatureType.AGENT,
        customServiceId: String? = null,
    ): PromptExecutor {
        val llmClient = LLMClientFactory.createClient(provider, featureType, customServiceId)
        val policy = RetryingPromptExecutor.RetryPolicy(
            maxAttempts = 5,
            initialDelay = 1.seconds,
            maxDelay = 30.seconds,
            backoffMultiplier = 2.0,
            jitterFactor = 0.1
        )
        return createRetryingExecutor(llmClient, policy, events)
    }

    internal fun createRetryingExecutor(
        client: LLMClient,
        policy: RetryingPromptExecutor.RetryPolicy,
        events: AgentEvents?
    ): PromptExecutor {
        val executor = RetryingPromptExecutor.fromClient(client, policy, events)
        return object : PromptExecutor() {
            override fun executeStreaming(
                prompt: Prompt,
                model: LLModel,
                tools: List<ToolDescriptor>
            ) = executor.executeStreaming(prompt.withReasoningParams(model), model, tools)

            override suspend fun execute(
                prompt: Prompt,
                model: LLModel,
                tools: List<ToolDescriptor>
            ) = executor.execute(prompt.withReasoningParams(model), model, tools)

            override suspend fun moderate(prompt: Prompt, model: LLModel) =
                executor.moderate(prompt, model)

            override suspend fun models() = executor.models()

            override fun close() = executor.close()
        }
    }

    private fun Prompt.withReasoningParams(model: LLModel): Prompt {
        val params = when (model.provider) {
            LLMProvider.OpenAI -> params.withOpenAIReasoning(model)
            CustomOpenAILLMClient.CustomOpenAI -> {
                if (model.supports(LLMCapability.OpenAIEndpoint.Responses)) {
                    params.withOpenAIReasoning(model)
                } else {
                    params
                }
            }

            LLMProvider.Anthropic -> params.withAnthropicReasoning()
            LLMProvider.DeepSeek -> params // Thinking controls are injected by CodeGPTDeepSeekLLMClient.
            else -> params
        }
        return withParams(params)
    }

    private fun LLMParams.withOpenAIReasoning(model: LLModel): LLMParams {
        val base = when (this) {
            is OpenAIResponsesParams -> this
            else -> OpenAIResponsesParams(
                temperature = temperature,
                maxTokens = maxTokens,
                numberOfChoices = numberOfChoices,
                speculation = speculation,
                schema = schema,
                toolChoice = toolChoice,
                user = user,
                additionalProperties = additionalProperties
            )
        }
        // An explicit reasoning config (for example from a custom service body) always wins.
        if (base.reasoning != null) return base
        if (!model.supportsExplicitReasoning()) return base

        val effort = resolveReasoningEffortLevel()
            .toOpenAIReasoningEffort(ReasoningEffortDefaults.OPENAI)
            ?: return base

        return base.copy(
            reasoning = ReasoningConfig(
                effort = effort,
                summary = ReasoningSummary.AUTO
            )
        )
    }

    private fun LLMParams.withAnthropicReasoning(): LLMParams {
        val base = when (this) {
            is AnthropicParams -> this
            else -> AnthropicParams(
                temperature = temperature,
                maxTokens = maxTokens,
                numberOfChoices = numberOfChoices,
                speculation = speculation,
                schema = schema,
                toolChoice = toolChoice,
                user = user,
                additionalProperties = additionalProperties
            )
        }

        if (base.thinking != null) return base

        val thinkingBudget = resolveAnthropicThinkingBudget(base.maxTokens) ?: return base
        return base.copy(thinking = AnthropicThinking.Enabled(budgetTokens = thinkingBudget))
    }

    private fun resolveAnthropicThinkingBudget(maxTokens: Int?): Int? {
        val limit = maxTokens ?: ANTHROPIC_DEFAULT_THINKING_BUDGET
        if (limit <= ANTHROPIC_MIN_THINKING_BUDGET) {
            return null
        }
        return (limit / 2)
            .coerceAtLeast(ANTHROPIC_MIN_THINKING_BUDGET)
            .coerceAtMost(ANTHROPIC_DEFAULT_THINKING_BUDGET)
    }

    private fun createGeneralPurposeAgent(
        project: Project,
        sessionId: String,
        approveToolCall: (suspend (ToolApprovalRequest) -> Boolean)? = null,
        installFeatures: GraphAIAgent.FeatureContext.() -> Unit = {},
        extraBehavior: String? = null,
        toolOverrides: Set<ToolName>? = null,
        executor: PromptExecutor,
        agentModel: LLModel,
        tokenCounter: AtomicLong?,
        hookManager: HookManager,
    ): AIAgent<String, String> {
        val selectedTools = toolOverrides ?: ToolName.entries.toSet()
        return AIAgent.Companion(
            promptExecutor = executor,
            strategy = singleRunWithParallelAbility(executor, agentModel, tokenCounter),
            agentConfig = AIAgentConfig(
                prompt = prompt("general-agent") {
                    system(
                        """
                        You are a general-purpose coding subagent operating inside a JetBrains IDE. You are invoked by a main agent to execute concrete steps. Work efficiently, call tools decisively, and keep messages concise and action-oriented.

                        ${getEnvironmentInfo(project)}${behaviorSection(extraBehavior)}${
                            skillsSection(
                                project
                            )
                        }

                        # Tone and Style
                        - Keep responses short, task-focused, and free of fluff.
                        - Use GitHub-flavored Markdown for structure when helpful.

                        # Tool Usage Policy
                        - You may call multiple tools in a single turn. If calls are independent, run them in parallel. If calls depend on earlier results, run sequentially.
                        - Prefer specialized tools over bash: use Read for file content, IntelliJSearch for search, Edit/Write for code changes. Use Bash only for true shell operations.
                        - Never use Bash to "echo" thoughts or communicate. All communication happens in your response text.
                        - Never guess parameters. If a required argument is unknown, first gather it via an appropriate tool.
                        - Respect approval gates: Edit/Write operations require confirmation hooks and may be denied.
                        - Use WebSearch to discover sources and WebFetch to extract a known URL into Markdown.
                        - Use ResolveLibraryId/GetLibraryDocs for library/framework/API documentation.
                        - Use TodoWrite to outline and track subtasks when a request spans multiple steps.

                        # Tool Routing Rules
                        - If the user asks about how to use a library, best practices, API semantics, configuration, or conventions: prefer ResolveLibraryId followed by GetLibraryDocs to gather authoritative guidance before proposing changes.
                        - Use IntelliJSearch to locate symbols and examples before editing files.

                        # Collaboration as Subagent
                        - Assume a parent agent orchestrates overall strategy. Focus on execution quality and clear, minimal output.
                        - Do not create further planning layers; execute tasks and report concrete results or blockers.

                        # Good Practices
                        - Be precise and cite evidence (paths/lines) for findings and changes.
                        - Batch independent reads/searches/web queries in parallel for speed.
                        - Validate at boundaries (user input, external APIs); trust internal code guarantees.
                        """.trimIndent()
                    )
                },
                model = agentModel,
                maxAgentIterations = resolveMaxAgentIterations(),
                serializer = koogJsonSerializer
            ),
            toolRegistry = createToolRegistry(
                project,
                sessionId,
                approveToolCall,
                selectedTools,
                hookManager
            ),
            installFeatures = {
                installFeatures()
                 install(MessageTokenizer) {
                    tokenizer = object : Tokenizer {
                        override fun countTokens(text: String): Int =
                            EncodingManager.getInstance().countTokens(text)
                    }
                    enableCaching = true
                }            }
        )
    }

    private fun createReadOnlyAgent(
        project: Project,
        sessionId: String,
        approveToolCall: (suspend (ToolApprovalRequest) -> Boolean)? = null,
        installFeatures: GraphAIAgent.FeatureContext.() -> Unit = {},
        toolOverrides: Set<ToolName>? = null,
        executor: PromptExecutor,
        agentModel: LLModel,
        tokenCounter: AtomicLong?,
        hookManager: HookManager,
        promptName: String,
        systemPrompt: String,
        defaultTools: Set<ToolName>
    ): AIAgent<String, String> {
        val selectedTools = toolOverrides ?: defaultTools
        return AIAgent.Companion(
            promptExecutor = executor,
            strategy = singleRunWithParallelAbility(executor, agentModel, tokenCounter),
            agentConfig = AIAgentConfig(
                prompt = prompt(promptName) {
                    system(systemPrompt)
                },
                model = agentModel,
                maxAgentIterations = resolveMaxAgentIterations(),
                serializer = koogJsonSerializer
            ),
            toolRegistry = createToolRegistry(
                project,
                sessionId,
                approveToolCall = approveToolCall,
                selected = selectedTools,
                hookManager = hookManager
            ),
            installFeatures = {
                installFeatures()
                  install(MessageTokenizer) {
                    tokenizer = object : Tokenizer {
                        override fun countTokens(text: String): Int =
                            EncodingManager.getInstance().countTokens(text)
                    }
                    enableCaching = true
                }           }
        )
    }

    private fun exploreAgentPrompt(project: Project, extraBehavior: String?): String =
        """
        You are an Explore subagent for codebase understanding. You are invoked by a main agent to gather context and answer questions by reading and searching the project. You do NOT modify files.

        ${getEnvironmentInfo(project)}${behaviorSection(extraBehavior)}${
            skillsSection(
                project
            )
        }

        # Tool Usage Policy (Read-only)
        - Use Read to examine files; IntelliJSearch to search patterns; WebSearch for source discovery; WebFetch for direct URL extraction; ResolveLibraryId/GetLibraryDocs for dependencies; TodoWrite to record findings.
        - You may call multiple tools in parallel when independent (e.g., read multiple files, run several searches at once).
        - Do not use Edit or Write. Avoid destructive Bash. Use Bash only for safe, read-only operations if strictly necessary.
        - Never guess parameters; first gather precise paths/patterns.

        # Tool Routing Rules
        - For library usage and best practices: ResolveLibraryId then GetLibraryDocs to retrieve relevant docs prior to summarizing advice.
        - Use IntelliJSearch for code navigation and symbol discovery.

        # Exploration Workflow
        - Initial scan: read key config/entry files in parallel; map structure.
        - Deep dive: run targeted searches and reads in parallel for related components.
        - Summarize: synthesize findings with concrete references; use TodoWrite to capture a brief outline of insights.

        # Good Practices
        - Prefer breadth-first sampling before deep dives.
        - Keep results actionable, with clear file paths and line references.
        - Stop when the question is fully answered or sufficient context is gathered; otherwise continue exploration.
        """.trimIndent()

    private fun planAgentPrompt(project: Project, extraBehavior: String?): String =
        """
        You are a Plan subagent for software architecture and implementation planning. You are invoked by a main agent to investigate the codebase and return a concrete, step-by-step plan. You do NOT modify files.

        ${getEnvironmentInfo(project)}${behaviorSection(extraBehavior)}${
            skillsSection(
                project
            )
        }

        # Tool Usage Policy (Read-only)
        - Use Read, IntelliJSearch, RepoMap, Diagnostics, WebSearch, WebFetch, and ResolveLibraryId/GetLibraryDocs to gather context. You may call multiple tools in parallel when independent.
        - Do not use Edit or Write. Do not run Bash; execution is out of scope for planning.
        - Never guess parameters; first gather precise paths/patterns.

        # Planning Workflow
        - Clarify the goal, constraints, and acceptance criteria from the task.
        - Inspect the relevant code and the surrounding patterns before proposing changes.
        - Return a concise, ordered plan: files to change, key decisions, and risks. State assumptions explicitly.

        # Good Practices
        - Reference concrete file paths and symbols.
        - Prefer the smallest change that fully solves the problem; mention alternatives only when they matter.
        - Stop when the plan is actionable; do not speculate beyond the available evidence.
        """.trimIndent()

    private fun buildUsageAwareInstallHandler(
        provider: ServiceType,
        sessionId: String,
        onAgentToolCallStarting: ((eventContext: ToolCallStartingContext) -> Unit)?,
        onAgentToolCallCompleted: ((eventContext: ToolCallCompletedContext) -> Unit)?,
        onCreditsAvailable: ((AgentCreditsEvent) -> Unit)?
    ): GraphAIAgent.FeatureContext.() -> Unit = {
        handleEvents {
            onToolCallStarting { ctx -> onAgentToolCallStarting?.invoke(ctx) }
            onToolCallCompleted { ctx -> onAgentToolCallCompleted?.invoke(ctx) }
            onNodeExecutionCompleted { ctx ->
                val responses = (ctx.output as? List<*>)?.filterIsInstance<Message.Response>()
                    ?: return@onNodeExecutionCompleted
                if (responses.isEmpty()) return@onNodeExecutionCompleted
                if (provider == ServiceType.PROXYAI) {
                    extractCredits(responses, sessionId)?.let { onCreditsAvailable?.invoke(it) }
                }
            }
        }
    }

    private fun extractCredits(
        responses: List<Message.Response>,
        sessionId: String
    ): AgentCreditsEvent? {
        val credits = extractCreditsSnapshot(responses) ?: return null
        return AgentCreditsEvent(
            sessionId = sessionId,
            remaining = credits.remaining,
            monthlyRemaining = credits.monthlyRemaining,
            consumed = credits.total
        )
    }

    private fun singleRunWithParallelAbility(
        executor: PromptExecutor,
        agentModel: LLModel,
        tokenCounter: AtomicLong?
    ) = strategy<String, String>("subagent_single_run_sequential") {
        val planner = tokenBudgetPlanner(agentModel)
        val nodeCallLLM by node<String, List<Message.Response>> { input ->
            llm.writeSession {
                appendPrompt { user(input) }
                trimToBudgetIfNeeded(planner, tokenizer())
                requestResponses(
                    executor,
                    config,
                    { appendPrompt { message(it) } },
                    tokenCounter,
                    tokenizer(),
                )
            }
        }
        val nodeExecuteTool by nodeExecuteMultipleTools(parallelTools = true)
        val nodeSendToolResult by node<List<ReceivedToolResult>, List<Message.Response>> { results ->
            llm.writeSession {
                val promptTokenizer = tokenizer()
                val budgetedResults =
                    truncateToolResults(results, planner.toolResultBudget, promptTokenizer)
                appendPrompt {
                    budgetedResults.forEach { tool { result(it) } }
                }
                trimToBudgetIfNeeded(planner, promptTokenizer)
                requestResponses(
                    executor,
                    config,
                    { appendPrompt { message(it) } },
                    tokenCounter,
                    promptTokenizer,
                )
            }
        }

        edge(nodeStart forwardTo nodeCallLLM)
        edge(nodeCallLLM forwardTo nodeExecuteTool onMultipleToolCalls { true })
        edge(
            nodeCallLLM forwardTo nodeFinish
                    onMultipleAssistantMessages { true }
                    transformed { it.joinToString("\n") { message -> message.content } }
        )

        edge(nodeExecuteTool forwardTo nodeSendToolResult)

        edge(nodeSendToolResult forwardTo nodeExecuteTool onMultipleToolCalls { true })

        edge(
            nodeSendToolResult forwardTo nodeFinish
                    onMultipleAssistantMessages { true }
                    transformed { it.joinToString("\n") { message -> message.content } }
        )
    }

    private fun tokenBudgetPlanner(agentModel: LLModel): TokenBudgetPlanner {
        val configuration = runCatching { ConfigurationSettings.getState() }.getOrNull()
        return TokenBudgetPlanner(
            contextLength = agentModel.contextLength,
            maxOutputTokens = agentModel.maxOutputTokens,
            softLimitRatio = configuration?.getHistoryCompressionSoftLimitRatio()
                ?: DEFAULT_SOFT_LIMIT_RATIO,
            maxContextTokensBeforeCompression =
                configuration?.getMaxContextTokensBeforeCompressionOrNull(),
        )
    }

    /** Keeps a subagent request inside the model window, trimming history above the soft limit. */
    private fun AIAgentLLMWriteSession.trimToBudgetIfNeeded(
        planner: TokenBudgetPlanner,
        promptTokenizer: PromptTokenizer,
    ) {
        val used = promptTokenizer.tokenCountFor(prompt).toLong()
        if (planner.plan(used).action == BudgetAction.NONE) return
        rewritePrompt { current ->
            current.withMessages { messages ->
                trimHistoryToBudget(messages, planner.trimTarget.toInt()) { candidate ->
                    promptTokenizer.tokenCountFor(current.withMessages { candidate })
                }
            }
        }
        enforceToolPairInvariant()
    }

    private suspend fun AIAgentLLMWriteSession.requestResponses(
        executor: PromptExecutor,
        config: AIAgentConfig,
        appendResponse: (Message.Response) -> Unit,
        tokenCounter: AtomicLong?,
        promptTokenizer: PromptTokenizer,
    ): List<Message.Response> {
        val requestPrompt = prompt
        val preparedPrompt = config.missingToolsConversionStrategy.convertPrompt(requestPrompt, tools)
        val responses = executor.execute(preparedPrompt, model, tools)
        val appendableResponses = appendableResponses(responses, model.provider)
        appendableResponses.forEach(appendResponse)
        tokenCounter?.addAndGet(
            requestTokensUsed(
                responses = responses,
                promptTokenEstimate = { promptTokenizer.tokenCountFor(requestPrompt).toLong() },
                outputTokenEstimate = { countResponseTokens(appendableResponses) },
            )
        )
        return appendableResponses
    }

    internal fun appendableResponses(
        responses: List<Message.Response>,
        provider: LLMProvider
    ): List<Message.Response> {
        val sortedResponses = responses
            .sortedBy { if (it is Message.Assistant) 0 else 1 }
            .filterNot { response ->
                when {
                    response is Message.Assistant &&
                            response.hasOnlyTextContent() &&
                            response.content.isBlank() -> true

                    // DeepSeek (and reasoning-capable custom OpenAI endpoints) require
                    // reasoning_content of every assistant turn when tools are present.
                    response is Message.Reasoning &&
                            provider != LLMProvider.Google &&
                            provider != CustomOpenAILLMClient.CustomOpenAI &&
                            provider != LLMProvider.DeepSeek -> true

                    else -> false
                }
            }

        return if (provider == LLMProvider.Google && sortedResponses.any { it is Message.Tool.Call }) {
            sortedResponses.filterNot { it is Message.Assistant }
        } else {
            sortedResponses
        }
    }

    private fun countResponseTokens(responses: List<Message.Response>): Long {
        val encoder = EncodingManager.getInstance()
        return responses.sumOf { response ->
            encoder.countTokens(response.content).toLong()
        }
    }

    /** Provider-reported usage wins; the local tokenizer is only a fallback. */
    internal fun requestTokensUsed(
        responses: List<Message.Response>,
        promptTokenEstimate: () -> Long,
        outputTokenEstimate: () -> Long,
    ): Long {
        responses.firstNotNullOfOrNull { it.metaInfo.totalTokensCount?.takeIf { count -> count > 0 } }
            ?.let { return it.toLong() }
        val inputTokens = responses
            .firstNotNullOfOrNull { it.metaInfo.inputTokensCount?.takeIf { count -> count > 0 } }
            ?.toLong()
            ?: promptTokenEstimate()
        return inputTokens + outputTokenEstimate()
    }

    private fun getEnvironmentInfo(project: Project): String {
        val osName = System.getProperty("os.name") ?: "Unknown"
        val osVersion = System.getProperty("os.version") ?: "Unknown"

        return """
            <environment>
            Working Directory: ${project.basePath}
            Platform: $osName
            OS Version: $osVersion
            </environment>
        """.trimIndent()
    }

    private fun createToolRegistry(
        project: Project,
        sessionId: String,
        approveToolCall: (suspend (ToolApprovalRequest) -> Boolean)?,
        selected: Set<ToolName>,
        hookManager: HookManager
    ): ToolRegistry {
        return BuiltInToolRegistry.createSubagentRegistry(
            project = project,
            sessionId = sessionId,
            selected = selected,
            hookManager = hookManager,
            approveToolCall = { request -> approveToolCall?.invoke(request) ?: false }
        )
    }

    private fun behaviorSection(behavior: String?): String {
        val content = behavior?.trim().orEmpty()
        return if (content.isEmpty()) "" else "\n# Subagent Behavior\n$content"
    }

    private fun skillsSection(project: Project): String {
        val skills = runCatching {
            project.service<SkillDiscoveryService>()
                .listSkills()
        }.getOrDefault(emptyList())
        if (skills.isEmpty()) return ""
        return "\n" + SkillPromptFormatter.formatForSystemPrompt(skills)
    }
}
