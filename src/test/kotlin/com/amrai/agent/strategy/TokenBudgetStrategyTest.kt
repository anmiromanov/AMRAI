package com.amrai.agent.strategy

import ai.koog.agents.core.agent.GraphAIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.agent.session.AIAgentLLMWriteSession
import ai.koog.agents.core.dsl.extension.HistoryCompressionStrategy
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.features.tokenizer.feature.MessageTokenizer
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.tokenizer.SimpleRegexBasedTokenizer
import ai.koog.serialization.typeToken
import com.amrai.agent.AgentEvents
import com.amrai.agent.MessageWithContext
import com.amrai.agent.koogJsonSerializer
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.agent.AgentCreditsEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class TokenBudgetStrategyTest : IntegrationTest() {

    private val model = LLModel(
        provider = LLMProvider.OpenAI,
        id = "budget-test-model",
        contextLength = 1_000,
        maxOutputTokens = 100,
    )
    private val planner = TokenBudgetPlanner(model.contextLength, model.maxOutputTokens)

    fun testHugeHistoryIsCompressedBeforeFirstRequest() {
        val compression = RecordingCompressionStrategy()
        val executor = RecordingExecutor()
        val events = RecordingEvents()

        val result = runAgent(
            prompt = hugePrompt(),
            message = "continue",
            strategy = compression,
            executor = executor,
            events = events,
        )

        assertThat(result).isEqualTo("done")
        assertThat(compression.invocations).isEqualTo(1)
        val requestTokens = estimatedTokens(executor.prompts.single())
        assertThat(requestTokens).isLessThan(planner.limit.toInt())
    }

    fun testRegularPromptDoesNotCompress() {
        val compression = RecordingCompressionStrategy()
        val executor = RecordingExecutor()

        val result = runAgent(
            prompt = prompt("budget-small") { system("instructions") },
            message = "hello",
            strategy = compression,
            executor = executor,
            events = RecordingEvents(),
        )

        assertThat(result).isEqualTo("done")
        assertThat(compression.invocations).isZero()
    }

    fun testFailedCompressionFallsBackToTrimAndStillRequests() {
        val compression = RecordingCompressionStrategy(fail = true)
        val executor = RecordingExecutor()

        val result = runAgent(
            prompt = hugePrompt(),
            message = "continue",
            strategy = compression,
            executor = executor,
            events = RecordingEvents(),
        )

        assertThat(result).isEqualTo("done")
        assertThat(compression.invocations).isEqualTo(1)
        assertThat(estimatedTokens(executor.prompts.single())).isLessThan(planner.limit.toInt())
    }

    fun testContextUsageUpdatedWithUsedAndLimit() {
        val events = RecordingEvents()

        runAgent(
            prompt = prompt("budget-small") { system("instructions") },
            message = "hello",
            strategy = RecordingCompressionStrategy(),
            executor = RecordingExecutor(),
            events = events,
        )

        val (used, limit) = events.contextUsage.last()
        assertThat(used).isPositive()
        assertThat(limit).isEqualTo(planner.limit)
    }

    private fun runAgent(
        prompt: Prompt,
        message: String,
        strategy: RecordingCompressionStrategy,
        executor: RecordingExecutor,
        events: RecordingEvents,
    ): String {
        val graphStrategy = SingleRunStrategyProvider().build(
            project = project,
            executor = executor,
            pendingMessageQueue = java.util.ArrayDeque(),
            historyCompressionConfig = HistoryCompressionConfig(
                compressionStrategy = strategy,
                budgetPlanner = planner,
            ),
            events = events,
            sessionId = "budget-session",
            provider = ServiceType.PROXYAI,
            stream = false,
        )
        val config = AIAgentConfig(
            prompt = prompt,
            model = model,
            maxAgentIterations = 20,
            serializer = koogJsonSerializer,
        )
        val agent = GraphAIAgent(
            inputType = typeToken<MessageWithContext>(),
            outputType = typeToken<String>(),
            promptExecutor = executor,
            agentConfig = config,
            strategy = graphStrategy,
            toolRegistry = ToolRegistry.EMPTY,
        ) {
            install(MessageTokenizer) {
                tokenizer = SimpleRegexBasedTokenizer()
                enableCaching = false
            }
        }
        return runBlocking { agent.run(MessageWithContext(message)) }
    }

    private fun hugePrompt(): Prompt = prompt("budget-huge") {
        system("system instructions")
        user("initial task")
        repeat(40) {
            assistant("filler ".repeat(50))
            user("next step")
        }
    }

    private fun estimatedTokens(prompt: Prompt): Int =
        SimpleRegexBasedTokenizer().let { tokenizer ->
            prompt.messages.sumOf { tokenizer.countTokens(it.content) }
        }

    private class RecordingCompressionStrategy(private val fail: Boolean = false) : HistoryCompressionStrategy() {
        var invocations = 0

        override suspend fun compress(llmSession: AIAgentLLMWriteSession, memoryMessages: List<Message>) {
            invocations++
            if (fail) error("compression failed")
            val systemMessages = llmSession.prompt.messages.filterIsInstance<Message.System>()
            llmSession.prompt = llmSession.prompt.withMessages { systemMessages }
        }
    }

    private class RecordingExecutor : PromptExecutor() {
        val prompts = mutableListOf<Prompt>()

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): List<Message.Response> {
            prompts += prompt
            return listOf(Message.Assistant("done", ResponseMetaInfo.Empty))
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = error("streaming is not used in this test")

        override suspend fun moderate(prompt: Prompt, model: LLModel) = error("moderation is not used")

        override fun close() = Unit
    }

    private class RecordingEvents : AgentEvents {
        val contextUsage = mutableListOf<Pair<Long, Long>>()

        override fun onQueuedMessagesResolved(message: MessageWithContext?) = Unit

        override fun onCreditsAvailable(event: AgentCreditsEvent) = Unit

        override fun onAgentException(provider: ServiceType, throwable: Throwable) = Unit

        override fun onContextUsageUpdated(usedTokens: Long, limitTokens: Long, compressed: Boolean) {
            contextUsage += usedTokens to limitTokens
        }
    }
}
