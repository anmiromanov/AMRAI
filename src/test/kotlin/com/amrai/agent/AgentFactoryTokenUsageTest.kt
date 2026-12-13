package com.amrai.agent

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test
import kotlin.time.Clock

class AgentFactoryTokenUsageTest {

    @Test
    fun `prefers provider reported total tokens`() {
        val used = AgentFactory.requestTokensUsed(
            responses = listOf(assistant(totalTokens = 500)),
            promptTokenEstimate = { error("local input estimate must not be used") },
            outputTokenEstimate = { error("local output estimate must not be used") },
        )

        assertThat(used).isEqualTo(500L)
    }

    @Test
    fun `adds local output estimate when only input is reported`() {
        val used = AgentFactory.requestTokensUsed(
            responses = listOf(assistant(inputTokens = 300)),
            promptTokenEstimate = { error("local input estimate must not be used") },
            outputTokenEstimate = { 50L },
        )

        assertThat(used).isEqualTo(350L)
    }

    @Test
    fun `falls back to local estimates without provider usage`() {
        val used = AgentFactory.requestTokensUsed(
            responses = listOf(assistant()),
            promptTokenEstimate = { 100L },
            outputTokenEstimate = { 20L },
        )

        assertThat(used).isEqualTo(120L)
    }

    private fun assistant(inputTokens: Int? = null, totalTokens: Int? = null) = Message.Assistant(
        "answer",
        ResponseMetaInfo(
            Clock.System.now(),
            inputTokensCount = inputTokens,
            totalTokensCount = totalTokens,
        ),
    )
}
