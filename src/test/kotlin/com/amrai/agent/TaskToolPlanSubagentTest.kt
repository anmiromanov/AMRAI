package com.amrai.agent

import ai.koog.agents.core.agent.GraphAIAgent
import com.intellij.openapi.components.service
import com.amrai.agent.tools.TaskTool
import com.amrai.credentials.CredentialsStore.CredentialKey.CustomServiceApiKeyById
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.hooks.HookManager
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.CustomServiceSettingsState
import com.amrai.settings.service.custom.CustomServicesSettings
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse
import java.util.UUID

class TaskToolPlanSubagentTest : IntegrationTest() {

    fun testPlanSubagentRegistryIsReadOnly() {
        configureCustomOpenAIService()
        val selection = service<ModelSettings>().getModelSelectionForFeature(FeatureType.AGENT)
        val agent = AgentFactory.createAgent(
            agentType = AgentType.PLAN,
            provider = ServiceType.CUSTOM_OPENAI,
            modelSelection = selection,
            project = project,
            sessionId = "session-${UUID.randomUUID()}",
            hookManager = HookManager(project)
        )

        val toolNames = (agent as GraphAIAgent<*, *>).toolRegistry.tools.map { it.name }
        assertThat(toolNames).contains("Read")
        assertThat(toolNames).doesNotContain("Write", "Edit", "Bash")
    }

    fun testTaskToolRunsPlanSubagentWithoutError() {
        configureCustomOpenAIService()
        expectCustomOpenAI(BasicHttpExchange { request ->
            assertThat(request.body["messages"].toString()).contains("Plan subagent")
            ResponseEntity(customOpenAiResponse("1. Read the code\n2. Write the plan"))
        })
        val selection = service<ModelSettings>().getModelSelectionForFeature(FeatureType.AGENT)
        val sessionId = "session-${UUID.randomUUID()}"
        ToolRunContext.register(sessionId, "parent-tool")
        val tool = TaskTool(project, sessionId, selection, RecordingEvents(), HookManager(project))

        val result = runBlocking {
            tool.execute(
                TaskTool.Args(
                    description = "draft plan",
                    prompt = "составь план",
                    subagentType = "plan"
                )
            )
        }

        assertThat(result.agentType).isEqualTo("plan")
        assertThat(result.output).contains("Write the plan")
        assertThat(result.output).doesNotStartWith("Error:")
    }

    private fun configureCustomOpenAIService(model: String = "custom-agent-model") {
        val settings = service<CustomServicesSettings>()
        val serviceState = CustomServiceSettingsState().apply {
            name = "Agent Test Custom Service"
            chatCompletionSettings.url =
                System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
            chatCompletionSettings.headers.clear()
            chatCompletionSettings.body.clear()
            chatCompletionSettings.body["model"] = model
            chatCompletionSettings.body["stream"] = false
        }
        settings.state.services.clear()
        settings.state.services.add(serviceState)
        setCredential(
            CustomServiceApiKeyById(requireNotNull(serviceState.id)),
            "TEST_API_KEY"
        )
        service<ModelSettings>().setModel(
            FeatureType.AGENT,
            serviceState.id,
            ServiceType.CUSTOM_OPENAI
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
            e("id", "task-plan-test"),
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

    private class RecordingEvents : AgentEvents {
        override fun onQueuedMessagesResolved(message: MessageWithContext?) = Unit
    }
}
