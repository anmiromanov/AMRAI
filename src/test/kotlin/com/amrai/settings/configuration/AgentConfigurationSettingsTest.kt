package com.amrai.settings.configuration

import ai.koog.prompt.executor.clients.openai.base.models.ReasoningEffort
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.amrai.agent.AgentFactory
import com.amrai.agent.ProxyAIAgent
import com.amrai.settings.models.ModelSelection
import com.amrai.settings.service.ServiceType
import com.amrai.ui.components.isReasoningEffortSupported
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AgentConfigurationSettingsTest {

    @Test
    fun `default max agent iterations is 1000`() {
        val state = ConfigurationSettingsState()
        assertThat(state.maxAgentIterations)
            .isEqualTo(AgentConfigurationDefaults.DEFAULT_MAX_AGENT_ITERATIONS)
        assertThat(state.maxAgentIterations).isEqualTo(1000)
    }

    @Test
    fun `normalization clamps values to configured bounds`() {
        assertThat(AgentConfigurationDefaults.normalizeMaxAgentIterations(5))
            .isEqualTo(AgentConfigurationDefaults.MIN_MAX_AGENT_ITERATIONS)
        assertThat(AgentConfigurationDefaults.normalizeMaxAgentIterations(-10))
            .isEqualTo(AgentConfigurationDefaults.MIN_MAX_AGENT_ITERATIONS)
        assertThat(AgentConfigurationDefaults.normalizeMaxAgentIterations(50000))
            .isEqualTo(AgentConfigurationDefaults.MAX_MAX_AGENT_ITERATIONS)
        assertThat(AgentConfigurationDefaults.normalizeMaxAgentIterations(500))
            .isEqualTo(500)
    }

    @Test
    fun `resolveMaxAgentIterations returns at least minimum value`() {
        val proxyIterations = ProxyAIAgent.resolveMaxAgentIterations()
        val factoryIterations = AgentFactory.resolveMaxAgentIterations()

        assertThat(proxyIterations).isGreaterThanOrEqualTo(AgentConfigurationDefaults.MIN_MAX_AGENT_ITERATIONS)
        assertThat(factoryIterations).isGreaterThanOrEqualTo(AgentConfigurationDefaults.MIN_MAX_AGENT_ITERATIONS)
    }

    @Test
    fun `default reasoning effort keeps provider defaults`() {
        val state = ConfigurationSettingsState()

        assertThat(state.reasoningEffort).isEqualTo(ReasoningEffortLevel.DEFAULT)
        assertThat(
            ReasoningEffortLevel.DEFAULT.toOpenAIReasoningEffort(ReasoningEffort.MEDIUM)
        ).isEqualTo(ReasoningEffort.MEDIUM)
        assertThat(ReasoningEffortLevel.DEFAULT.toDeepSeekReasoningEffort("high"))
            .isEqualTo("high")
    }

    @Test
    fun `reasoning levels map to provider values`() {
        assertThat(ReasoningEffortLevel.LOW.toOpenAIReasoningEffort(ReasoningEffort.MEDIUM))
            .isEqualTo(ReasoningEffort.LOW)
        assertThat(ReasoningEffortLevel.MEDIUM.toOpenAIReasoningEffort(ReasoningEffort.MEDIUM))
            .isEqualTo(ReasoningEffort.MEDIUM)
        assertThat(ReasoningEffortLevel.HIGH.toOpenAIReasoningEffort(ReasoningEffort.MEDIUM))
            .isEqualTo(ReasoningEffort.HIGH)

        assertThat(ReasoningEffortLevel.LOW.toDeepSeekReasoningEffort("high")).isEqualTo("low")
        assertThat(ReasoningEffortLevel.MEDIUM.toDeepSeekReasoningEffort("high")).isEqualTo("medium")
        assertThat(ReasoningEffortLevel.HIGH.toDeepSeekReasoningEffort("high")).isEqualTo("high")
    }

    @Test
    fun `off level does not request reasoning controls`() {
        assertThat(ReasoningEffortLevel.OFF.toOpenAIReasoningEffort(ReasoningEffort.MEDIUM)).isNull()
        assertThat(ReasoningEffortLevel.OFF.toDeepSeekReasoningEffort("high")).isNull()
    }

    @Test
    fun `reasoning controls are gated by model capabilities`() {
        val nonReasoningModel = LLModel(provider = LLMProvider.OpenAI, id = "gpt-4.1")
        val thinkingModel = LLModel(
            provider = LLMProvider.OpenAI,
            id = "gpt-5.4",
            capabilities = listOf(LLMCapability.Thinking)
        )
        val inferredReasoningModel = LLModel(provider = LLMProvider.OpenAI, id = "gpt-5.1")

        assertThat(nonReasoningModel.supportsExplicitReasoning()).isFalse()
        assertThat(thinkingModel.supportsExplicitReasoning()).isTrue()
        assertThat(inferredReasoningModel.supportsExplicitReasoning()).isTrue()
    }

    @Test
    fun `reasoning effort control is gated for the selected provider and model`() {
        assertThat(
            isReasoningEffortSupported(
                selection(ServiceType.OPENAI, LLModel(LLMProvider.OpenAI, "gpt-4.1"))
            )
        ).isFalse()
        assertThat(
            isReasoningEffortSupported(
                selection(
                    ServiceType.OPENAI,
                    LLModel(LLMProvider.OpenAI, "gpt-5.4", listOf(LLMCapability.Thinking))
                )
            )
        ).isTrue()
        assertThat(
            isReasoningEffortSupported(
                selection(ServiceType.DEEPSEEK, LLModel(LLMProvider.DeepSeek, "deepseek-v4-pro"))
            )
        ).isTrue()
        assertThat(
            isReasoningEffortSupported(
                selection(ServiceType.DEEPSEEK, LLModel(LLMProvider.DeepSeek, "deepseek-chat"))
            )
        ).isFalse()
        assertThat(
            isReasoningEffortSupported(
                selection(ServiceType.ANTHROPIC, LLModel(LLMProvider.Anthropic, "claude-sonnet-4-6"))
            )
        ).isFalse()
    }

    private fun selection(provider: ServiceType, model: LLModel): ModelSelection =
        ModelSelection(provider = provider, llmModel = model, displayName = model.id)
}
