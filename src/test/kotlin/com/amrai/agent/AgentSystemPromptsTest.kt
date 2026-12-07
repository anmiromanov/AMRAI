package com.amrai.agent

import com.amrai.settings.service.ServiceType
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class AgentSystemPromptsTest : IntegrationTest() {

    fun testDeepSeekSystemPromptMatchesOpenAiPrompt() {
        val openAiPrompt = AgentSystemPrompts.createSystemPrompt(project, ServiceType.OPENAI, null)
        val deepSeekPrompt = AgentSystemPrompts.createSystemPrompt(project, ServiceType.DEEPSEEK, null)

        assertThat(deepSeekPrompt)
            .describedAs("DeepSeek must receive the OpenAI-style agent system prompt")
            .isEqualTo(openAiPrompt)
        assertThat(deepSeekPrompt).isNotBlank()
    }

    fun testDeepSeekSystemPromptDiffersFromAnthropicPrompt() {
        val anthropicPrompt = AgentSystemPrompts.createSystemPrompt(project, ServiceType.ANTHROPIC, null)
        val deepSeekPrompt = AgentSystemPrompts.createSystemPrompt(project, ServiceType.DEEPSEEK, null)

        assertThat(deepSeekPrompt)
            .describedAs("DeepSeek must not fall back to the Anthropic agent system prompt")
            .isNotEqualTo(anthropicPrompt)
    }
}
