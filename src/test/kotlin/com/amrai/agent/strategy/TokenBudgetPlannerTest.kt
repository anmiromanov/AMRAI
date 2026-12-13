package com.amrai.agent.strategy

import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.tokenizer.PromptTokenizer
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test
import kotlin.time.Clock

class TokenBudgetPlannerTest {

    // limit = 1000 - 200 = 800, soft limit = 640
    private val planner = TokenBudgetPlanner(
        contextLength = 1_000,
        maxOutputTokens = 200,
        softLimitRatio = 0.8,
    )

    @Test
    fun `below soft limit requires no action`() {
        assertThat(planner.plan(639).action).isEqualTo(BudgetAction.NONE)
        assertThat(planner.plan(0).action).isEqualTo(BudgetAction.NONE)
    }

    @Test
    fun `between soft limit and limit compresses`() {
        assertThat(planner.plan(640).action).isEqualTo(BudgetAction.COMPRESS)
        assertThat(planner.plan(700).action).isEqualTo(BudgetAction.COMPRESS)
    }

    @Test
    fun `at or above limit compresses and falls back to trim`() {
        assertThat(planner.plan(800).action).isEqualTo(BudgetAction.COMPRESS)
        assertThat(planner.plan(1_500).action).isEqualTo(BudgetAction.COMPRESS)
        assertThat(planner.plan(1_500, compressionFailed = true).action).isEqualTo(BudgetAction.TRIM)
    }

    @Test
    fun `budget exposes configured limits`() {
        assertThat(planner.limit).isEqualTo(800)
        assertThat(planner.softLimit).isEqualTo(640)
        assertThat(planner.budget(400)).isEqualTo(Budget(used = 400, limit = 800, softLimit = 640))
    }

    @Test
    fun `defaults to 128k context when model is unknown`() {
        val default = TokenBudgetPlanner(contextLength = null, maxOutputTokens = null)
        assertThat(default.limit).isEqualTo(128_000)
    }

    @Test
    fun `defaults to compressing at 60 percent of the budget`() {
        val default = TokenBudgetPlanner(contextLength = 1_000, maxOutputTokens = 200)
        assertThat(default.softLimit).isEqualTo(480)
        assertThat(default.plan(479).action).isEqualTo(BudgetAction.NONE)
        assertThat(default.plan(480).action).isEqualTo(BudgetAction.COMPRESS)
    }

    @Test
    fun `absolute cap lowers the soft limit`() {
        val capped = TokenBudgetPlanner(
            contextLength = 1_000,
            maxOutputTokens = 200,
            softLimitRatio = 0.8,
            maxContextTokensBeforeCompression = 500,
        )
        assertThat(capped.softLimit).isEqualTo(500)
        assertThat(capped.plan(500).action).isEqualTo(BudgetAction.COMPRESS)
    }

    @Test
    fun `non-positive cap is ignored`() {
        val uncapped = TokenBudgetPlanner(
            contextLength = 1_000,
            maxOutputTokens = 200,
            softLimitRatio = 0.8,
            maxContextTokensBeforeCompression = 0,
        )
        assertThat(uncapped.softLimit).isEqualTo(640)
    }

    @Test
    fun `prefers reported token usage over tokenizer estimate`() {
        val prompt = Prompt(
            messages = listOf(Message.Assistant("answer", ResponseMetaInfo(Clock.System.now(), totalTokensCount = 500))),
            id = "budget",
        )

        assertThat(prompt.estimatedTokens(FixedTokenizer)).isEqualTo(500)
    }

    @Test
    fun `falls back to tokenizer when no usage was reported`() {
        val prompt = Prompt(messages = emptyList(), id = "budget")

        assertThat(prompt.estimatedTokens(FixedTokenizer)).isEqualTo(10)
    }

    private object FixedTokenizer : PromptTokenizer {
        override fun tokenCountFor(message: Message): Int = 10
        override fun tokenCountFor(prompt: Prompt): Int = 10
    }
}
