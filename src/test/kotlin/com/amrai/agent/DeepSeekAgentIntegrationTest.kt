package com.amrai.agent

import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import com.intellij.openapi.components.service
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.RequestEntity
import testsupport.http.exchange.StreamHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createTempDirectory
import kotlin.io.path.createTempFile
import kotlin.io.path.writeText

class DeepSeekAgentIntegrationTest : IntegrationTest() {

    fun testDeepSeekAgentPassesReasoningBackInsideToolLoop() {
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        service<ModelSettings>().setModel(FeatureType.AGENT, "deepseek-flash", ServiceType.DEEPSEEK)
        val fixture = createReadFixture("DeepSeek fixture")

        // The first request asks for the file read tool call and attaches reasoning content.
        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/chat/completions")
                assertThat(request.method).isEqualTo("POST")
                assertThat(extractPromptText(request)).contains("Read the fixture and repeat its contents")
                val path = fixture.path.replace("\\", "\\\\")
                deepSeekToolCallChunks("""{"file_path":"$path"}""")
            }
        )

        // The second request must carry the assistant reasoning_content back verbatim, otherwise
        // the real DeepSeek API would answer with HTTP 400 while `tools` are present.
        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/chat/completions")
                assertThat(request.method).isEqualTo("POST")
                assertThat(request.body["tools"]).isNotNull
                assertThat(extractPromptText(request)).contains(fixture.renderedResult)
                assertThat(extractAssistantReasoningContents(request))
                    .describedAs("every assistant turn must carry the reasoning_content field")
                    .isNotEmpty
                    .allSatisfy { reasoning -> assertThat(reasoning).isNotBlank() }
                deepSeekTextChunks("DeepSeek read: ${fixture.contents}")
            }
        )

        val result = runAgent(ServiceType.DEEPSEEK, "Read the fixture and repeat its contents")

        assertThat(result.output).isEqualTo("DeepSeek read: ${fixture.contents}")
        assertThat(result.events.text.toString()).contains("DeepSeek read: ${fixture.contents}")
    }

    /**
     * Two consecutive tool calls followed by a final text answer exercise the later iterations of
     * the loop (the place where the real DeepSeek 400 used to appear). Tool call chunks deliberately
     * omit the stream `id`, so the client must synthesize stable ids that still match the results.
     */
    fun testDeepSeekAgentCompletesMultiStepToolLoopWithSyntheticIds() {
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        service<ModelSettings>().setModel(FeatureType.AGENT, "deepseek-flash", ServiceType.DEEPSEEK)
        val fixture = createReadFixture("multi-step fixture")
        val secondFixture = createReadFixture("fixture found")

        // Turn 1: Read tool call streamed without an id; reasoning attached.
        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(extractPromptText(request)).contains("Inspect the fixture then search for it")
                val path = fixture.path.replace("\\", "\\\\")
                deepSeekIdlessToolCallChunks(arguments = """{"file_path":"$path"}""", reasoning = "First look.")
            }
        )

        // Turn 2: history carries reasoning + tool_calls with the synthetic id and the matching result.
        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(request.body["tools"]).isNotNull
                assertThat(extractPromptText(request)).contains(fixture.renderedResult)
                assertHistoryToolPairing(request)
                val secondPath = secondFixture.path.replace("\\", "\\\\")
                deepSeekToolCallChunks(
                    arguments = """{"file_path":"$secondPath"}""",
                    reasoning = "Now search for it.",
                    toolName = "Read",
                    callIndexLabel = "second"
                )
            }
        )

        // Turn 3: both prior assistant turns keep their reasoning, and both tool results agree with
        // the ids sent in tool_calls.
        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(request.body["tools"]).isNotNull
                assertThat(extractPromptText(request)).contains(secondFixture.renderedResult)
                assertHistoryToolPairing(request)
                val reasonings = extractAssistantReasoningContents(request)
                assertThat(reasonings.filter { !it.isNullOrBlank() })
                    .describedAs("every assistant turn must keep its reasoning_content")
                    .hasSize(2)
                deepSeekTextChunks("All done.")
            }
        )

        val result = runAgent(
            ServiceType.DEEPSEEK,
            "Inspect the fixture then search for it and confirm"
        )

        assertThat(result.output).contains("All done.")
    }

    /**
     * Rollback/checkpoint restore feeds a previously persisted history to the next run. The
     * reasoning that belonged to a restored tool-call assistant turn must be sent back verbatim,
     * otherwise DeepSeek rejects the request with HTTP 400 while `tools` are present.
     */
    fun testDeepSeekAgentKeepsRestoredCheckpointReasoningAfterRollback() {
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        service<ModelSettings>().setModel(FeatureType.AGENT, "deepseek-flash", ServiceType.DEEPSEEK)

        val sessionId = "session-${UUID.randomUUID()}"
        val restoredReasoning = "Restored chain of thought from the checkpoint."
        val restoredHistory = listOf(
            Message.System("System prompt of the restored session.", RequestMetaInfo.Empty),
            Message.User("Restored task", RequestMetaInfo.Empty),
            Message.Assistant("Restored preamble", ResponseMetaInfo.Empty),
            Message.Reasoning(content = restoredReasoning, metaInfo = ResponseMetaInfo.Empty),
            Message.Tool.Call(
                id = "call_restored",
                tool = "Read",
                content = """{"file_path":"a.txt"}""",
                metaInfo = ResponseMetaInfo.Empty
            ),
            Message.Tool.Result(
                id = "call_restored",
                tool = "Read",
                content = "1\tfile body",
                metaInfo = RequestMetaInfo.Empty
            )
        )
        val continuations = ConcurrentHashMap<String, PendingRunContinuation>()
        continuations[sessionId] = PendingRunContinuation(
            messageHistory = restoredHistory,
            input = MessageWithContext("Continue after rollback")
        )

        expectDeepSeek(
            StreamHttpExchange { request ->
                assertThat(request.body["tools"]).isNotNull
                assertThat(extractPromptText(request)).contains("Continue after rollback")
                assertThat(extractAssistantReasoningContents(request))
                    .describedAs("the restored assistant turn must keep its reasoning_content")
                    .contains(restoredReasoning)
                assertHistoryToolPairing(request)
                deepSeekTextChunks("Resumed after rollback.")
            }
        )

        val result = runAgent(
            provider = ServiceType.DEEPSEEK,
            userMessage = "Continue after rollback",
            sessionId = sessionId,
            pendingRunContinuations = continuations
        )

        assertThat(result.output).contains("Resumed after rollback.")
    }

    private fun assertHistoryToolPairing(request: RequestEntity) {
        val messages = request.body["messages"] as? List<*> ?: return
        val maps = messages.mapNotNull { it as? Map<*, *> }
        val calledIds = maps
            .filter { it["role"] == "assistant" }
            .flatMap { it["tool_calls"] as? List<*> ?: emptyList<Any?>() }
            .mapNotNull { (it as? Map<*, *>)?.get("id") as? String }
        val resultIds = maps
            .filter { it["role"] == "tool" }
            .mapNotNull { it["tool_call_id"] as? String }

        assertThat(calledIds).isNotEmpty
        assertThat(calledIds)
            .describedAs("synthesized tool call ids must be non-empty")
            .allSatisfy { id -> assertThat(id).isNotBlank() }
        assertThat(resultIds)
            .describedAs("every tool_call_id must match an earlier tool call id")
            .allSatisfy { resultId -> assertThat(calledIds).contains(resultId) }
    }

    private fun runAgent(
        provider: ServiceType,
        userMessage: String,
        sessionId: String = "session-${UUID.randomUUID()}",
        pendingRunContinuations: ConcurrentHashMap<String, PendingRunContinuation> = ConcurrentHashMap()
    ): AgentRunResult {
        val events = RecordingAgentEvents()
        val checkpointStorage = JVMFilePersistenceStorageProvider(createTempDirectory("deepseek-agent-test"))
        val service = ProxyAIAgent.createService(
            project = project,
            checkpointStorage = checkpointStorage,
            provider = provider,
            events = events,
            sessionId = sessionId,
            pendingMessages = ConcurrentHashMap(),
            pendingRunContinuations = pendingRunContinuations
        )

        var agentId: String? = null
        return try {
            val output = runBlocking {
                val agent = service.createAgent()
                agentId = agent.id
                agent.run(MessageWithContext(userMessage))
            }
            AgentRunResult(output, events)
        } finally {
            agentId?.let { id ->
                runBlocking { service.removeAgentWithId(id) }
            }
        }
    }

    private fun deepSeekTextChunks(text: String): List<String> = listOf(
        deepSeekStreamChunk(delta = jsonMap(e("content", text))),
        deepSeekStreamChunk(delta = jsonMap(), finishReason = "stop"),
        "[DONE]"
    )

    private fun deepSeekToolCallChunks(
        arguments: String,
        reasoning: String = "I need to read the fixture file first.",
        toolName: String = "Read",
        callIndexLabel: String = "deepseek_read"
    ): List<String> = listOf(
        deepSeekStreamChunk(delta = jsonMap(e("reasoning_content", reasoning))),
        deepSeekStreamChunk(
            delta = jsonMap(
                e(
                    "tool_calls",
                    jsonArray(
                        jsonMap(
                            e("index", 0),
                            e("id", "call_$callIndexLabel"),
                            e("type", "function"),
                            e("function", jsonMap(e("name", toolName), e("arguments", "")))
                        )
                    )
                )
            )
        ),
        deepSeekStreamChunk(
            delta = jsonMap(
                e(
                    "tool_calls",
                    jsonArray(
                        jsonMap(
                            e("index", 0),
                            e("function", jsonMap(e("arguments", arguments)))
                        )
                    )
                )
            )
        ),
        deepSeekStreamChunk(delta = jsonMap(), finishReason = "tool_calls"),
        "[DONE]"
    )

    /** Tool call chunks whose stream never delivers a `tool_call` id (the client must synthesize one). */
    private fun deepSeekIdlessToolCallChunks(arguments: String, reasoning: String): List<String> = listOf(
        deepSeekStreamChunk(delta = jsonMap(e("reasoning_content", reasoning))),
        deepSeekStreamChunk(
            delta = jsonMap(
                e(
                    "tool_calls",
                    jsonArray(
                        jsonMap(
                            e("index", 0),
                            e("type", "function"),
                            e("function", jsonMap(e("name", "Read"), e("arguments", "")))
                        )
                    )
                )
            )
        ),
        deepSeekStreamChunk(
            delta = jsonMap(
                e(
                    "tool_calls",
                    jsonArray(
                        jsonMap(
                            e("index", 0),
                            e("function", jsonMap(e("arguments", arguments)))
                        )
                    )
                )
            )
        ),
        deepSeekStreamChunk(delta = jsonMap(), finishReason = "tool_calls"),
        "[DONE]"
    )

    private fun deepSeekStreamChunk(
        delta: Map<String, Any?>,
        finishReason: String? = null
    ): String = jsonMapResponse(
        e("id", "chatcmpl-deepseek"),
        e("object", "chat.completion.chunk"),
        e("created", 1),
        e("model", "deepseek-flash"),
        e("system_fingerprint", ""),
        e(
            "choices",
            jsonArray(
                jsonMap(
                    e("index", 0),
                    e("delta", delta),
                    e("finish_reason", finishReason)
                )
            )
        )
    )

    private fun extractPromptText(request: RequestEntity): String {
        val messages = request.body["messages"] as? List<*> ?: return ""
        return messages.joinToString("\n") { message ->
            when (val content = (message as? Map<*, *>)?.get("content")) {
                is String -> content
                null -> ""
                else -> content.toString()
            }
        }
    }

    private fun extractAssistantReasoningContents(request: RequestEntity): List<String?> {
        val messages = request.body["messages"] as? List<*> ?: return emptyList()
        return messages
            .mapNotNull { it as? Map<*, *> }
            .filter { it["role"] == "assistant" }
            .map { it["reasoning_content"] as? String }
    }

    private fun createReadFixture(contents: String): ReadFixture {
        val path = createTempFile("deepseek-agent-read-", ".txt")
        path.writeText(contents)
        return ReadFixture(
            path = path.toAbsolutePath().toString(),
            contents = contents,
            renderedResult = "1\t$contents"
        )
    }

    private data class AgentRunResult(
        val output: String,
        val events: RecordingAgentEvents
    )

    private data class ReadFixture(
        val path: String,
        val contents: String,
        val renderedResult: String
    )

    private class RecordingAgentEvents : AgentEvents {
        val text = StringBuilder()

        override fun onTextReceived(text: String) {
            this.text.append(text)
        }

        override fun onQueuedMessagesResolved(message: MessageWithContext?) = Unit
    }
}
