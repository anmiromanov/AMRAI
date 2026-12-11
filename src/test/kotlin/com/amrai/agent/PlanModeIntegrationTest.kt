package com.amrai.agent

import ai.koog.agents.core.agent.GraphAIAgent
import ai.koog.agents.snapshot.providers.file.JVMFilePersistenceStorageProvider
import com.intellij.openapi.components.service
import com.amrai.credentials.CredentialsStore.CredentialKey.CustomServiceApiKeyById
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.CustomServiceSettingsState
import com.amrai.settings.service.custom.CustomServicesSettings
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.RequestEntity
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class PlanModeIntegrationTest : IntegrationTest() {

    fun testPlanModeRegistryContainsOnlyReadOnlyTools() {
        configureCustomOpenAIService()
        val service = createService(planMode = true)
        val agent = runBlocking { service.createAgent() }
        try {
            val toolNames = (agent as GraphAIAgent<*, *>).toolRegistry.tools.map { it.name }

            assertThat(toolNames).contains("Read", "IntelliJSearch", "Diagnostics", "TodoWrite", "Bash", "Task")
            assertThat(toolNames).doesNotContain(
                "Write",
                "Edit",
                "ExecuteRunConfiguration",
                "Breakpoint",
                "DebugSessionControl"
            )
        } finally {
            runBlocking { service.removeAgentWithId(agent.id) }
        }
    }

    fun testPlanModeBlocksWriteToolCall() {
        configureCustomOpenAIService()
        val target = createTempDirectory("plan-mode-write").resolve("blocked.txt")
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(extractPromptText(request)).contains("create a file")
            ResponseEntity(
                customOpenAiToolCallResponse(
                    "Write",
                    jsonMapResponse(e("file_path", target.toString()), e("content", "should not exist"))
                )
            )
        })
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(request.body.toString()).contains("Write")
            ResponseEntity(customOpenAiResponse("File was not created in plan mode"))
        })

        val output = runAgent(planMode = true, userMessage = "create a file")

        assertThat(output).isEqualTo("File was not created in plan mode")
        assertThat(target.exists()).isFalse()
    }

    fun testPlanModeBlocksMutatingBashCommand() {
        configureCustomOpenAIService()
        val target = createTempDirectory("plan-mode-bash").resolve("blocked.txt")
        val command = "echo hacked > $target"
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(extractPromptText(request)).contains("run a command")
            ResponseEntity(customOpenAiToolCallResponse("Bash", jsonMapResponse("command", command)))
        })
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(request.body.toString()).contains("Blocked by Plan Mode")
            ResponseEntity(customOpenAiResponse("Command was blocked"))
        })

        val output = runAgent(planMode = true, userMessage = "run a command")

        assertThat(output).isEqualTo("Command was blocked")
        assertThat(target.exists()).isFalse()
    }

    fun testPlanModeAllowsReadTool() {
        configureCustomOpenAIService()
        val fixture = createTempDirectory("plan-mode-read").resolve("fixture.txt")
        fixture.writeText("Plan read fixture")
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(extractPromptText(request)).contains("read the file")
            ResponseEntity(
                customOpenAiToolCallResponse("Read", jsonMapResponse("file_path", fixture.toString()))
            )
        })
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(request.body.toString()).contains("Plan read fixture")
            ResponseEntity(customOpenAiResponse("Read the fixture"))
        })

        val output = runAgent(planMode = true, userMessage = "read the file")

        assertThat(output).isEqualTo("Read the fixture")
    }

    fun testWriteIsAllowedAfterPlanModeIsDisabled() {
        configureCustomOpenAIService()
        val target = createTempDirectory("plan-mode-disabled").resolve("created.txt")
        val approvals = AtomicInteger(0)
        val events = RecordingEvents {
            approvals.incrementAndGet()
            true
        }
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(extractPromptText(request)).contains("create a file")
            ResponseEntity(
                customOpenAiToolCallResponse(
                    "Write",
                    jsonMapResponse(e("file_path", target.toString()), e("content", "created content"))
                )
            )
        })
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(request.body.toString()).contains("created content")
            ResponseEntity(customOpenAiResponse("File created"))
        })

        val output = runAgent(planMode = false, userMessage = "create a file", events = events)

        assertThat(output).isEqualTo("File created")
        assertThat(approvals.get()).isPositive()
        assertThat(target.exists()).isTrue()
        assertThat(target.readText()).isEqualTo("created content")
    }

    private fun runAgent(
        planMode: Boolean,
        userMessage: String,
        events: RecordingEvents = RecordingEvents()
    ): String {
        val service = createService(planMode, events)
        var agentId: String? = null
        return try {
            runBlocking {
                val agent = service.createAgent()
                agentId = agent.id
                agent.run(MessageWithContext(userMessage))
            }
        } finally {
            agentId?.let { id -> runBlocking { service.removeAgentWithId(id) } }
        }
    }

    private fun createService(
        planMode: Boolean,
        events: RecordingEvents = RecordingEvents()
    ) = ProxyAIAgent.createService(
        project = project,
        checkpointStorage = JVMFilePersistenceStorageProvider(createTempDirectory("plan-mode-storage")),
        provider = ServiceType.CUSTOM_OPENAI,
        events = events,
        sessionId = "session-${UUID.randomUUID()}",
        pendingMessages = ConcurrentHashMap(),
        pendingRunContinuations = ConcurrentHashMap(),
        planMode = planMode
    )

    private fun configureCustomOpenAIService() {
        // Other integration tests share the project and may leave permission/hook rules behind.
        resetProjectSettings()
        val settings = service<CustomServicesSettings>()
        val serviceState = CustomServiceSettingsState().apply {
            name = "Plan Mode Test Service"
            chatCompletionSettings.url =
                System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
            chatCompletionSettings.headers.clear()
            chatCompletionSettings.body.clear()
            chatCompletionSettings.body["model"] = "custom-agent-model"
            chatCompletionSettings.body["stream"] = false
        }
        settings.state.services.clear()
        settings.state.services.add(serviceState)
        setCredential(CustomServiceApiKeyById(requireNotNull(serviceState.id)), "TEST_API_KEY")
        service<ModelSettings>().setModel(FeatureType.AGENT, serviceState.id, ServiceType.CUSTOM_OPENAI)
    }

    private fun resetProjectSettings() {
        val file = File(project.basePath ?: "", ".proxyai/settings.json")
        file.parentFile.mkdirs()
        file.writeText("""{"ignore":[],"permissions":{"allow":[],"ask":[],"deny":[]},"hooks":{}}""")
        Files.setLastModifiedTime(
            file.toPath(),
            FileTime.fromMillis(System.currentTimeMillis() + 1000)
        )
    }

    private fun customOpenAiToolCallResponse(toolName: String, arguments: String): String {
        return jsonMapResponse(
            e(
                "choices",
                jsonArray(
                    jsonMap(
                        e("finish_reason", "tool_calls"),
                        e("index", 0),
                        e(
                            "message",
                            jsonMap(
                                e("role", "assistant"),
                                e("content", null),
                                e(
                                    "tool_calls",
                                    jsonArray(
                                        jsonMap(
                                            e("id", "call_plan_mode"),
                                            e("type", "function"),
                                            e(
                                                "function",
                                                jsonMap(
                                                    e("name", toolName),
                                                    e("arguments", arguments)
                                                )
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            ),
            e("created", 1),
            e("id", "plan-mode-test"),
            e("model", "custom-agent-model"),
            e("object", "chat.completion"),
            e(
                "usage",
                jsonMap(
                    e("prompt_tokens", 1),
                    e("completion_tokens", 1),
                    e("total_tokens", 2)
                )
            )
        )
    }

    private fun customOpenAiResponse(text: String): String {
        return jsonMapResponse(
            e(
                "choices",
                jsonArray(
                    jsonMap(
                        e("finish_reason", "stop"),
                        e("index", 0),
                        e("message", jsonMap(e("role", "assistant"), e("content", text)))
                    )
                )
            ),
            e("created", 1),
            e("id", "plan-mode-test"),
            e("model", "custom-agent-model"),
            e("object", "chat.completion"),
            e(
                "usage",
                jsonMap(
                    e("prompt_tokens", 1),
                    e("completion_tokens", 1),
                    e("total_tokens", 2)
                )
            )
        )
    }

    private fun extractPromptText(request: RequestEntity): String {
        val messages = request.body["messages"] as? List<*> ?: return ""
        return messages.joinToString("\n") { message ->
            (message as? Map<*, *>)?.get("content")?.toString().orEmpty()
        }
    }

    private class RecordingEvents(
        private val approve: suspend (ToolApprovalRequest) -> Boolean = { false }
    ) : AgentEvents {
        override fun onQueuedMessagesResolved(message: MessageWithContext?) = Unit
        override suspend fun approveToolCall(request: ToolApprovalRequest): Boolean = approve(request)
    }
}
