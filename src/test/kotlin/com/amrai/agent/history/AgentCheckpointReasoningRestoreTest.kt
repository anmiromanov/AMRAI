package com.amrai.agent.history

import ai.koog.agents.snapshot.feature.AgentCheckpointData
import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.executor.clients.openai.base.models.OpenAITool
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolFunction
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.serialization.JSONObject
import com.amrai.agent.clients.CodeGPTDeepSeekLLMClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A restored checkpoint feeds the next DeepSeek request. The reasoning that accompanied a tool-call
 * assistant turn must survive the checkpoint round-trip, otherwise the strict provider answers with
 * HTTP 400 (`Missing reasoning_content`).
 */
class AgentCheckpointReasoningRestoreTest : IntegrationTest() {

    private val json = Json

    fun testRestoredCheckpointKeepsReasoningContentForToolCallTurns() {
        val storage = JVMFilePersistenceStorageProvider(
            createTempDirectory("amrai-checkpoint-reasoning-")
        )
        val agentId = "reasoning-restore-${UUID.randomUUID()}"
        val toolReasoning = "I should inspect the file before answering."
        val finalReasoning = "The file content is known now."

        val history = listOf(
            Message.System("You are a test agent.", RequestMetaInfo.Empty),
            Message.User("Read the file and summarize it", RequestMetaInfo.Empty),
            Message.Assistant("Working on it", ResponseMetaInfo.Empty),
            Message.Reasoning(content = toolReasoning, metaInfo = ResponseMetaInfo.Empty),
            Message.Tool.Call(
                id = "call_1",
                tool = "Read",
                content = """{"file_path":"a.txt"}""",
                metaInfo = ResponseMetaInfo.Empty
            ),
            Message.Tool.Result(
                id = "call_1",
                tool = "Read",
                content = "1\tfile body",
                metaInfo = RequestMetaInfo.Empty
            ),
            Message.Assistant("The file contains the body.", ResponseMetaInfo.Empty),
            Message.Reasoning(content = finalReasoning, metaInfo = ResponseMetaInfo.Empty)
        )

        runBlocking {
            storage.saveCheckpoint(
                agentId,
                AgentCheckpointData(
                    checkpointId = "checkpoint-1",
                    createdAt = Instant.parse("2026-02-04T00:00:00Z"),
                    nodePath = "$agentId/single_run/nodeExecuteTool",
                    lastOutput = JSONObject(emptyMap()),
                    messageHistory = history,
                    version = 0
                )
            )
        }

        val restored = runBlocking { storage.getCheckpoints(agentId).single() }
        assertThat(restored.messageHistory.filterIsInstance<Message.Reasoning>().map { it.content })
            .describedAs("checkpoint round-trip must keep reasoning messages")
            .containsExactly(toolReasoning, finalReasoning)

        // Mirror the resume path: sanitize the restored history and append the next user message.
        val sanitized = AgentMessageHistorySanitizer.sanitizeForNewUserTurn(
            restored.messageHistory + Message.User("Continue", RequestMetaInfo.Empty)
        )
        val prompt = Prompt(messages = sanitized, id = "restored-checkpoint")
        val tools = listOf(
            OpenAITool(OpenAIToolFunction(name = "Read", description = "Reads a file"))
        )

        val body = CodeGPTDeepSeekLLMClient.buildPromptRequestBody(
            prompt = prompt,
            modelId = "deepseek-v4-pro",
            tools = tools
        )
        val messages = json.parseToJsonElement(body)
            .jsonObject.getValue("messages")
            .jsonArray
            .map { it.jsonObject }
        val assistants = messages.filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        val toolCallAssistant = assistants.single { it.containsKey("tool_calls") }
        assertThat(toolCallAssistant.getValue("tool_calls").jsonArray).hasSize(1)
        assertThat(toolCallAssistant.getValue("reasoning_content").jsonPrimitive.content)
            .describedAs("reasoning must stay attached to the restored tool-call turn")
            .isEqualTo(toolReasoning)

        assertThat(assistants.last().getValue("reasoning_content").jsonPrimitive.content)
            .describedAs("the final assistant turn must keep its reasoning too")
            .isEqualTo(finalReasoning)
    }
}
