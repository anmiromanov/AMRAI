package com.amrai.agent.strategy

import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.prompt.dsl.Prompt
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.tokenizer.PromptTokenizer
import com.amrai.tokens.truncateTokensWithGap

/** Token budget of a single LLM request. */
data class Budget(val used: Long, val limit: Long, val softLimit: Long) {
    val percent: Int get() = if (limit <= 0) 0 else (used * 100 / limit).toInt()
}

enum class BudgetAction { NONE, COMPRESS, TRIM }

data class BudgetPlan(val action: BudgetAction, val reason: String = "")

/** Compress once the prompt reaches 60% of the input budget. */
internal const val DEFAULT_SOFT_LIMIT_RATIO = 0.6

/**
 * Decides whether a prompt fits the model context before it is sent.
 *
 * [limit] is the input budget: the model context length minus the reserved output tokens.
 * The planner compresses above [softLimit] — a fraction of the budget or the absolute
 * [maxContextTokensBeforeCompression] ceiling, whichever is lower — and trims as a fallback.
 */
class TokenBudgetPlanner(
    contextLength: Long?,
    maxOutputTokens: Long?,
    private val safetyMargin: Double = 0.05,
    softLimitRatio: Double = DEFAULT_SOFT_LIMIT_RATIO,
    maxContextTokensBeforeCompression: Long? = null,
) {
    val limit: Long = ((contextLength ?: 128_000L) - (maxOutputTokens ?: 0L)).coerceAtLeast(1L)
    val softLimit: Long = (limit * softLimitRatio).toLong()
        .let { ratioLimit ->
            maxContextTokensBeforeCompression?.takeIf { it > 0 }?.let { minOf(ratioLimit, it) } ?: ratioLimit
        }
        .coerceAtLeast(1L)
    val effectiveLimit: Long = (limit * (1 - safetyMargin)).toLong().coerceAtLeast(1L)
    val trimTarget: Long = softLimit

    /** Upper bound for a single batch of tool results (~25% of the input budget). */
    val toolResultBudget: Int = (limit * 0.25).toInt()

    fun budget(used: Long): Budget = Budget(used, limit, softLimit)

    fun plan(used: Long, compressionFailed: Boolean = false): BudgetPlan = when {
        used < softLimit -> BudgetPlan(BudgetAction.NONE, "within soft limit")
        compressionFailed -> BudgetPlan(BudgetAction.TRIM, "compression failed, trim to $trimTarget")
        used < effectiveLimit -> BudgetPlan(BudgetAction.COMPRESS, "above soft limit")
        else -> BudgetPlan(BudgetAction.COMPRESS, "near hard limit, trim if compression fails")
    }
}

/** Tokens already spent in [this] prompt: the provider report when known, otherwise an estimate. */
internal fun Prompt.estimatedTokens(tokenizer: PromptTokenizer): Long =
    if (latestTokenUsage > 0) latestTokenUsage.toLong() else tokenizer.tokenCountFor(this).toLong()

/** Estimate of tokens a fresh user message will add to the prompt. */
internal fun PromptTokenizer.estimateTokens(text: String): Long =
    tokenCountFor(Message.User(text, RequestMetaInfo.Empty)).toLong()

/**
 * Caps a batch of tool results to [maxTotalTokens] before it is appended to the prompt.
 * Keeps the head and tail of each oversized result.
 */
internal fun truncateToolResults(
    results: List<ReceivedToolResult>,
    maxTotalTokens: Int,
    tokenizer: PromptTokenizer,
): List<ReceivedToolResult> {
    if (results.isEmpty() || maxTotalTokens <= 0) return results
    val counts = results.map { tokenizer.tokenCountFor(it.toMessage()) }
    if (counts.sum() <= maxTotalTokens) return results
    val perResult = (maxTotalTokens / results.size).coerceAtLeast(1)
    return results.mapIndexed { index, result ->
        if (counts[index] <= perResult) result
        else result.copy(content = result.content.truncateTokensWithGap(perResult))
    }
}
