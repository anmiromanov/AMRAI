package com.amrai.agent

import com.amrai.settings.service.ServiceType
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.time.LocalDate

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

    fun testPlanModeAddsReadOnlySectionToSystemPrompt() {
        val regular = AgentSystemPrompts.createSystemPrompt(project, ServiceType.OPENAI, null)
        val planMode = AgentSystemPrompts.createSystemPrompt(project, ServiceType.OPENAI, null, planMode = true)

        assertThat(regular).doesNotContain("# Plan Mode")
        assertThat(planMode)
            .contains("# Plan Mode")
            .contains("You are in read-only plan mode")
            .startsWith(regular.substringBefore("# Plan Mode").trimEnd().take(64))
    }

    fun testSystemPromptDoesNotDependOnCalendarDate() {
        val today = LocalDate.now().toString()
        listOf(ServiceType.OPENAI, ServiceType.DEEPSEEK, ServiceType.ANTHROPIC, ServiceType.GOOGLE)
            .forEach { provider ->
                val prompt = AgentSystemPrompts.createSystemPrompt(project, provider, null)
                assertThat(prompt)
                    .describedAs("${provider.name} system prompt must stay stable across days")
                    .doesNotContain(today)
                    .doesNotContain("{{CURRENT_DATE}}")
            }
    }
}
