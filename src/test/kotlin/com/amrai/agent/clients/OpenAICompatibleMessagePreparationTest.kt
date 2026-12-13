package com.amrai.agent.clients

import ai.koog.prompt.executor.clients.openai.base.models.Content
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIFunction
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolCall
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class OpenAICompatibleMessagePreparationTest : IntegrationTest() {

    private fun user(text: String) = OpenAIMessage.User(content = Content.Text(text))

    private fun assistantToolCall(vararg ids: String) = OpenAIMessage.Assistant(
        content = null,
        toolCalls = ids.map { id ->
            OpenAIToolCall(id = id, function = OpenAIFunction(name = "read_file", arguments = "{}"))
        }
    )

    private fun toolResult(toolCallId: String) =
        OpenAIMessage.Tool(content = Content.Text("body"), toolCallId = toolCallId)

    fun test01pairsAnAnonymousToolCallWithAnAnonymousResultPositionally() {
        val sanitized = sanitizeToolCallPairs(
            listOf(
                user("task"),
                assistantToolCall(""),
                toolResult("")
            )
        )

        val assistant = sanitized.filterIsInstance<OpenAIMessage.Assistant>().single()
        val tool = sanitized.filterIsInstance<OpenAIMessage.Tool>().single()

        assertThat(assistant.toolCalls).hasSize(1)
        assertThat(assistant.toolCalls!!.single().id).isNotBlank()
        assertThat(tool.toolCallId).isEqualTo(assistant.toolCalls!!.single().id)
    }

    fun test02keepsOnlyTheAnsweredCallWhenAResultIsMissing() {
        val sanitized = sanitizeToolCallPairs(
            listOf(
                user("task"),
                assistantToolCall("call_1", "call_2"),
                toolResult("call_1")
            )
        )

        val assistant = sanitized.filterIsInstance<OpenAIMessage.Assistant>().single()
        val tools = sanitized.filterIsInstance<OpenAIMessage.Tool>()

        assertThat(assistant.toolCalls!!.map { it.id }).containsExactly("call_1")
        assertThat(tools.map { it.toolCallId }).containsExactly("call_1")
    }

    fun test03detachesDanglingToolCallsFromAnAssistantTurnWithText() {
        val sanitized = sanitizeToolCallPairs(
            listOf(
                user("task"),
                OpenAIMessage.Assistant(
                    content = Content.Text("I will call a tool"),
                    toolCalls = listOf(
                        OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
                    )
                )
            )
        )

        val assistant = sanitized.filterIsInstance<OpenAIMessage.Assistant>().single()
        assertThat(assistant.toolCalls).isNull()
        assertThat(assistant.content?.text()).isEqualTo("I will call a tool")
    }

    fun test04dropsAnOrphanToolResultWithoutAPrecedingCall() {
        val sanitized = sanitizeToolCallPairs(
            listOf(
                user("task"),
                toolResult("call_x"),
                OpenAIMessage.Assistant(content = Content.Text("done"))
            )
        )

        assertThat(sanitized).hasSize(2)
        assertThat(sanitized[0]).isInstanceOf(OpenAIMessage.User::class.java)
        assertThat(sanitized[1]).isInstanceOf(OpenAIMessage.Assistant::class.java)
    }

    fun test05doesNotFillMissingReasoningWhenToolsAreAbsent() {
        val messages = listOf(OpenAIMessage.Assistant(content = Content.Text("plain")))
        val result = messages.fillMissingReasoningContentForDeepSeek(toolsPresent = false)

        val assistant = result.single() as OpenAIMessage.Assistant
        assertThat(assistant.reasoningContent).isNull()
    }

    fun test06classifiesDeepSeekChatAndThinkingModels() {
        assertThat(isDeepSeekReasonerModel("deepseek-chat")).isFalse()
        assertThat(isDeepSeekReasonerModel("deepseek-reasoner")).isTrue()
        assertThat(isDeepSeekReasonerModel("deepseek-flash")).isTrue()
        assertThat(isDeepSeekReasonerModel("deepseek-v4-pro")).isTrue()
    }

    fun test07dropsReasoningOnlyBeforeTheLastUserTurn() {
        val messages = listOf(
            user("first"),
            OpenAIMessage.Assistant(content = Content.Text("done"), reasoningContent = "old thought"),
            user("second"),
            OpenAIMessage.Assistant(
                content = null,
                reasoningContent = "current thought",
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
                )
            )
        )

        val assistants = messages.clearCompletedTurnReasoning().filterIsInstance<OpenAIMessage.Assistant>()

        assertThat(assistants[0].reasoningContent).isNull()
        assertThat(assistants[1].reasoningContent).isEqualTo("current thought")
    }
}
