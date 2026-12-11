package com.amrai.agent.strategy

import ai.koog.agents.core.agent.session.AIAgentLLMWriteSession
import ai.koog.prompt.message.ContentPart
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger { }

/**
 * Applies [sanitizeCompressedHistory] to the session prompt right after a history compression.
 */
internal fun AIAgentLLMWriteSession.sanitizeHistoryAfterCompression() {
    rewritePrompt { prompt ->
        val cleaned = sanitizeCompressedHistory(prompt.messages)
        logDroppedMessages(prompt.messages.size, cleaned.size, "history compression")
        prompt.withMessages { cleaned }
    }
}

/** Enforces the tool-call/result invariant before an LLM request. */
internal fun AIAgentLLMWriteSession.enforceToolPairInvariant() {
    rewritePrompt { prompt ->
        val cleaned = ensureNoUnansweredToolCalls(prompt.messages)
        logDroppedMessages(prompt.messages.size, cleaned.size, "tool-pair invariant")
        prompt.withMessages { cleaned }
    }
}

/**
 * Drops every tool call that has no result together with its partial results, and every orphan
 * result. Strict providers reject such a history with a 400, so it must never be sent.
 */
internal fun ensureNoUnansweredToolCalls(messages: List<Message>): List<Message> =
    dropDanglingToolTurns(messages)

private fun logDroppedMessages(before: Int, after: Int, reason: String) {
    if (after != before) {
        logger.warn { "Dropped ${before - after} dangling tool message(s) from history ($reason) before the LLM request" }
    }
}

/**
 * Fallback history trim used when LLM compression fails: keeps the system/instructions prefix and
 * the opening user task, then keeps the longest recent tail (at whole-turn boundaries) that fits
 * [maxTokens]. Tool pairs stay complete because [ensureNoUnansweredToolCalls] runs on the result.
 */
internal fun trimHistoryToBudget(
    messages: List<Message>,
    maxTokens: Int,
    countTokens: (List<Message>) -> Int,
): List<Message> {
    if (messages.isEmpty() || countTokens(messages) <= maxTokens) return messages

    // The user message being processed right now must survive the trim.
    val currentUser = messages.last().takeIf { it is Message.User }
    val history = if (currentUser != null) messages.dropLast(1) else messages
    val tail = currentUser?.let { listOf(it) } ?: emptyList()

    val prefixLength = leadingPreservedCount(history)
    val prefix = history.take(prefixLength)
    val body = history.drop(prefixLength)

    // Cut only where a new turn can start: a user message or a fresh tool-call group.
    for (start in 1 until body.size) {
        val isBoundary = body[start] is Message.User ||
            (body[start] is Message.Tool.Call && body[start - 1] !is Message.Tool.Call)
        if (!isBoundary) continue
        val candidate = ensureNoUnansweredToolCalls(prefix + body.drop(start) + tail)
        if (countTokens(candidate) <= maxTokens) return candidate
    }

    return ensureNoUnansweredToolCalls(prefix + tail)
}

private fun leadingPreservedCount(messages: List<Message>): Int {
    var index = 0
    while (index < messages.size && messages[index] is Message.System) index++
    if (index < messages.size && messages[index] is Message.User) index++
    return index
}

/**
 * Cleans up a compressed history so it stays valid for strict providers such as DeepSeek.
 *
 * Compression strategies (e.g. [CODE_AGENT_COMPRESSION]) insert a synthetic assistant/user summary
 * turn right after the first user message. DeepSeek requires every assistant turn to be either a model
 * turn with its reasoning or a valid tool turn, so the summary is first folded into the preceding user
 * message, and tool-call turns whose results were lost by compression are dropped.
 *
 * When the cleanup removes the final assistant turn that carried the tool calls, a short user
 * continuation message is appended so the next request ends with a user turn, like any normal turn.
 */
internal fun sanitizeCompressedHistory(messages: List<Message>): List<Message> {
    val collapsed = collapseCompressionSummary(messages)
    val cleaned = ensureNoUnansweredToolCalls(collapsed)
    val removedTrailingTurn = collapsed.size != cleaned.size &&
        collapsed.lastOrNull() !is Message.User &&
        cleaned.lastOrNull() is Message.User
    return if (removedTrailingTurn && cleaned.isNotEmpty()) {
        cleaned + Message.User(COMPRESSION_CONTINUATION, RequestMetaInfo.Empty)
    } else {
        cleaned
    }
}

private const val COMPRESSION_SUMMARY_MARKER = "[CONTEXT RESTORATION INITIATED]"

private const val COMPRESSION_CONTINUATION =
    "Continue working on the task from where it stopped. Use the compressed context above and do " +
        "not repeat the steps that were already completed."

private fun isCompressionSummaryTurn(message: Message): Boolean =
    message is Message.Assistant && message.content.contains(COMPRESSION_SUMMARY_MARKER)

private fun isCompressionConfirmation(message: Message): Boolean =
    message is Message.User && message.content.contains("your progress", ignoreCase = true)

/** Index of the last leading user message in [messages], skipping a system/instructions prefix. */
private fun lastLeadingUserIndex(messages: List<Message>): Int {
    var lastUser = -1
    for (index in messages.indices) {
        when (messages[index]) {
            is Message.System -> Unit
            is Message.User -> lastUser = index
            else -> return lastUser
        }
    }
    return lastUser
}

/**
 * Folds the synthetic summary assistant turn (and the user confirmation that follows it) into the
 * preceding user message, leaving the rest of the compressed history untouched.
 */
private fun collapseCompressionSummary(messages: List<Message>): List<Message> {
    val summaryIndex = messages.indexOfFirst(::isCompressionSummaryTurn)
    if (summaryIndex < 0) {
        return messages
    }

    val summary = messages[summaryIndex] as Message.Assistant
    val facts = summary.content
        .substringAfter("<compressed_facts>", missingDelimiterValue = summary.content)
        .substringBefore("</compressed_facts>")
        .trim()
        .ifBlank { summary.content }

    // Merge the summary into the user message that opened the conversation, right before the summary.
    val headerIndex = lastLeadingUserIndex(messages.subList(0, summaryIndex))
    val header = messages.getOrNull(headerIndex) as? Message.User
    val mergedUser = if (header != null) {
        Message.User(
            parts = header.parts + ContentPart.Text(facts),
            metaInfo = header.metaInfo,
            cacheControl = header.cacheControl,
        )
    } else {
        Message.User(facts, summary.metaInfo.toRequestMetaInfo())
    }

    val beforeSummary = messages.subList(0, summaryIndex).filterIndexed { index, _ ->
        headerIndex < 0 || index != headerIndex
    }
    var next = summaryIndex + 1
    if (next < messages.size && isCompressionConfirmation(messages[next])) {
        next++
    }
    return beforeSummary + mergedUser + messages.subList(next, messages.size)
}

/**
 * Drops tool-call turns whose results are missing, together with any partial results that follow.
 * A `Message.Tool.Result` that is not preceded by its call is dropped as well.
 */
private fun dropDanglingToolTurns(messages: List<Message>): List<Message> {
    val result = mutableListOf<Message>()
    var index = 0
    while (index < messages.size) {
        when (val message = messages[index]) {
            is Message.Tool.Call -> {
                val calls = mutableListOf<Message.Tool.Call>()
                while (index < messages.size && messages[index] is Message.Tool.Call) {
                    calls += messages[index] as Message.Tool.Call
                    index++
                }
                val results = mutableListOf<Message.Tool.Result>()
                while (index < messages.size && messages[index] is Message.Tool.Result) {
                    val toolResult = messages[index] as Message.Tool.Result
                    if (toolResult.id == null || calls.any { it.id == toolResult.id }) {
                        results += toolResult
                    }
                    index++
                }
                val answeredIds = results.map { it.id }.toSet()
                if (calls.all { it.id == null || it.id in answeredIds }) {
                    result += calls
                    result += results
                }
            }

            is Message.Tool.Result -> {
                // A result without a preceding call cannot be sent to strict providers.
                index++
            }

            else -> {
                result += message
                index++
            }
        }
    }
    return result
}

private fun ai.koog.prompt.message.ResponseMetaInfo.toRequestMetaInfo(): RequestMetaInfo =
    RequestMetaInfo(timestamp = timestamp, metadata = metadata)
