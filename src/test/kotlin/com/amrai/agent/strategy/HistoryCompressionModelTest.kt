package com.amrai.agent.strategy

import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.amrai.agent.clients.CustomOpenAILLMClient
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class HistoryCompressionModelTest {

    @Test
    fun `deepseek reasoner is summarized on deepseek chat`() {
        val result = resolveHistoryCompressionModel(
            LLModel(LLMProvider.DeepSeek, "deepseek-reasoner"),
            configuredModelId = null,
        )

        assertThat(result?.provider).isEqualTo(LLMProvider.DeepSeek)
        assertThat(result?.id).isEqualTo("deepseek-chat")
    }

    @Test
    fun `deepseek chat keeps the agent model`() {
        val result = resolveHistoryCompressionModel(
            LLModel(LLMProvider.DeepSeek, "deepseek-chat"),
            configuredModelId = null,
        )

        assertThat(result).isNull()
    }

    @Test
    fun `configured model wins over the agent model`() {
        val result = resolveHistoryCompressionModel(
            LLModel(CustomOpenAILLMClient.CustomOpenAI, "expensive-model"),
            configuredModelId = "cheap-model",
        )

        assertThat(result?.provider).isEqualTo(CustomOpenAILLMClient.CustomOpenAI)
        assertThat(result?.id).isEqualTo("cheap-model")
    }

    @Test
    fun `custom openai without a configured model keeps the agent model`() {
        val result = resolveHistoryCompressionModel(
            LLModel(CustomOpenAILLMClient.CustomOpenAI, "expensive-model"),
            configuredModelId = " ",
        )

        assertThat(result).isNull()
    }

    @Test
    fun `configured model equal to the agent model keeps the agent model`() {
        val result = resolveHistoryCompressionModel(
            LLModel(CustomOpenAILLMClient.CustomOpenAI, "same-model"),
            configuredModelId = "same-model",
        )

        assertThat(result).isNull()
    }
}
