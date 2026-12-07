package com.amrai.agent

import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import com.amrai.agent.clients.CustomOpenAILLMClient
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

/**
 * Subagents built by [AgentFactory] run on non-streaming requests and must keep the reasoning of
 * every assistant turn for DeepSeek, otherwise the next tool-loop request is rejected with 400.
 */
class AgentFactoryAppendableResponsesTest : IntegrationTest() {

    fun testKeepsReasoningForDeepSeekToolLoop() {
        val responses = listOf(
            Message.Reasoning(content = "I need to read the file.", metaInfo = ResponseMetaInfo.Empty),
            Message.Tool.Call(
                id = "call_1",
                tool = "Read",
                content = """{"path":"a.txt"}""",
                metaInfo = ResponseMetaInfo.Empty
            )
        )

        val actual = AgentFactory.appendableResponses(responses, LLMProvider.DeepSeek)

        // Sorting inside appendableResponses keeps assistants first and everything else in order;
        // the reasoning turn must survive so the tool loop can pass `reasoning_content` back.
        assertThat(actual.map { it::class.simpleName }).containsExactly("Reasoning", "Call")
    }

    fun testKeepsReasoningForCustomOpenAIProvider() {
        val responses = listOf(
            Message.Reasoning(content = "thinking", metaInfo = ResponseMetaInfo.Empty),
            Message.Tool.Call(id = "call_2", tool = "Bash", content = "{}", metaInfo = ResponseMetaInfo.Empty)
        )

        val actual = AgentFactory.appendableResponses(responses, CustomOpenAILLMClient.CustomOpenAI)

        assertThat(actual).hasSize(2)
        assertThat(actual.filterIsInstance<Message.Reasoning>().single().content).isEqualTo("thinking")
    }

    fun testDropsReasoningForOtherProviders() {
        val responses = listOf(
            Message.Reasoning(content = "thinking", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("Final answer", metaInfo = ResponseMetaInfo.Empty)
        )

        val actual = AgentFactory.appendableResponses(responses, LLMProvider.OpenAI)

        assertThat(actual.map { it::class.simpleName }).containsExactly("Assistant")
    }
}