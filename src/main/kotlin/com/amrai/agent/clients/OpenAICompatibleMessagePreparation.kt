package com.amrai.agent.clients

import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolCall
import ai.koog.prompt.message.Message
import com.intellij.openapi.diagnostic.Logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

private val sanitizerLogger = Logger.getInstance("AMRAI.OpenAICompatibleMessagePreparation")

/**
 * Single entry point for DeepSeek history preparation, shared by [CustomOpenAILLMClient] and
 * [CodeGPTDeepSeekLLMClient] so both clients serialize an identical, provider-valid history.
 *
 * The order matters: consecutive turns are merged first, reasoning is then re-attached to the tool
 * call it belongs to, unpaired tool calls/results are dropped, every assistant turn gains an
 * explicit (possibly empty) `reasoning_content` when the thinking model is given tools, and
 * finally reasoning is stripped from completed turns.
 */
internal fun prepareDeepSeekMessages(
    messages: List<OpenAIMessage>,
    isReasoner: Boolean,
    hasTools: Boolean,
): List<OpenAIMessage> =
    normalizeOpenAICompatibleMessages(
        messages = messages,
        isDeepSeek = true,
        isReasoner = isReasoner,
    )
        .withAttachedReasoningContent()
        .let(::sanitizeToolCallPairs)
        .fillMissingReasoningContentForDeepSeek(toolsPresent = isReasoner && hasTools)
        .clearCompletedTurnReasoning()

/**
 * Re-attaches `reasoning_content` to assistant tool-call turns.
 *
 * When a provider response contains reasoning and tool calls, Koog lists `Message.Reasoning` before
 * `Message.Tool.Call`, so [convertPromptToMessages] splits them into two assistant turns. DeepSeek
 * rejects a tool call whose reasoning has already been sent in a previous turn with HTTP 400, so
 * such a pair is merged back into a single assistant message. Only the structure of the mapped
 * history is inspected; the exact original flagging is not needed.
 */
internal fun List<OpenAIMessage>.withAttachedReasoningContent(): List<OpenAIMessage> {
    // A tool-call assistant turn without its own reasoning inherits the reasoning of the closest
    // reasoning turn, as long as only a tool result (or nothing) separates them.
    val reasoningByToolCallTurn = HashMap<Int, String>()
    var pendingReasoning: String? = null
    forEachIndexed { index, message ->
        when {
            message is OpenAIMessage.Assistant &&
                !message.toolCalls.isNullOrEmpty() &&
                message.reasoningContent == null -> {
                // Reasoning belongs to exactly one assistant turn; do not reuse it for a later call
                // that the model made without thinking output.
                pendingReasoning?.let {
                    reasoningByToolCallTurn[index] = it
                    pendingReasoning = null
                }
            }

            message is OpenAIMessage.Assistant && isPureReasoning(message) -> {
                pendingReasoning = message.reasoningContent
            }

            message is OpenAIMessage.Assistant -> pendingReasoning = null

            message is OpenAIMessage.Tool -> Unit

            else -> pendingReasoning = null
        }
    }

    if (reasoningByToolCallTurn.isEmpty()) {
        return this
    }

    return mapIndexed { index, message ->
        val reasoning = reasoningByToolCallTurn[index]
        if (message is OpenAIMessage.Assistant && reasoning != null) {
            OpenAIMessage.Assistant(
                content = message.content,
                reasoningContent = reasoning,
                audio = message.audio,
                name = message.name,
                refusal = message.refusal,
                toolCalls = message.toolCalls,
                annotations = message.annotations,
            )
        } else {
            message
        }
    }
}

/** Koog duplicates reasoning into `content`; such a turn holds no standalone assistant text. */
private fun isPureReasoning(message: OpenAIMessage.Assistant): Boolean =
    message.toolCalls.isNullOrEmpty() &&
        message.reasoningContent != null &&
        message.content?.text() == message.reasoningContent

/**
 * Drops tool calls without results and results without calls. Strict providers (DeepSeek) reject a
 * request where a `tool_calls` assistant turn is not followed by a `tool` message for every id.
 *
 * Anonymous calls get a synthetic id, and anonymous results are matched to anonymous calls
 * positionally (their `tool_call_id` is rewritten to the synthetic call id), mirroring the pairing
 * used at the [Message] layer for restored histories.
 */
internal fun sanitizeToolCallPairs(messages: List<OpenAIMessage>): List<OpenAIMessage> {
    val sanitized = mutableListOf<OpenAIMessage>()
    var index = 0

    while (index < messages.size) {
        val message = messages[index]
        if (message is OpenAIMessage.Assistant && !message.toolCalls.isNullOrEmpty()) {
            val originalCalls = message.toolCalls.orEmpty()
            val anonymousAt = originalCalls.map { it.id.isBlank() }
            val calls = originalCalls.map { call ->
                if (call.id.isBlank()) {
                    OpenAIToolCall(id = UUID.randomUUID().toString(), function = call.function)
                } else {
                    call
                }
            }

            var next = index + 1
            val results = mutableListOf<OpenAIMessage.Tool>()
            while (next < messages.size && messages[next] is OpenAIMessage.Tool) {
                results += messages[next] as OpenAIMessage.Tool
                next++
            }

            val used = BooleanArray(calls.size)
            val matchedResults = mutableListOf<OpenAIMessage.Tool>()
            for (result in results) {
                val matchIndex = if (!result.toolCallId.isBlank()) {
                    calls.indices.firstOrNull { i -> !used[i] && calls[i].id == result.toolCallId } ?: -1
                } else {
                    calls.indices.firstOrNull { i -> !used[i] && anonymousAt[i] } ?: -1
                }
                if (matchIndex >= 0) {
                    used[matchIndex] = true
                    matchedResults += if (result.toolCallId.isBlank()) {
                        OpenAIMessage.Tool(content = result.content, toolCallId = calls[matchIndex].id)
                    } else {
                        result
                    }
                }
            }

            val answeredCalls = calls.filterIndexed { i, _ -> used[i] }
            if (answeredCalls.isNotEmpty()) {
                sanitized += message.withToolCalls(answeredCalls)
                sanitized += matchedResults
            } else if (!message.content?.text().isNullOrBlank()) {
                // Keep the assistant text but detach the dangling tool calls from it.
                sanitized += message.withToolCalls(null)
            }

            val droppedCalls = calls.size - answeredCalls.size
            val droppedResults = results.size - matchedResults.size
            if (droppedCalls > 0 || droppedResults > 0) {
                sanitizerLogger.debug(
                    "sanitizeToolCallPairs dropped $droppedCalls unpaired tool call(s) and " +
                        "$droppedResults unpaired tool result(s)"
                )
            }

            index = next
            continue
        }

        // A result without a preceding tool-call turn cannot be sent to a strict provider.
        if (message !is OpenAIMessage.Tool) {
            sanitized += message
        }
        index++
    }

    return sanitized
}

private fun OpenAIMessage.Assistant.withToolCalls(calls: List<OpenAIToolCall>?): OpenAIMessage.Assistant =
    OpenAIMessage.Assistant(
        content = content,
        reasoningContent = reasoningContent,
        audio = audio,
        name = name,
        refusal = refusal,
        toolCalls = calls?.takeIf { it.isNotEmpty() },
        annotations = annotations,
    )

/**
 * DeepSeek's thinking mode treats a missing `reasoning_content` field as an error when `tools` are
 * present, even for turns where the model produced an empty chain of thought. Fill the field with
 * an empty string for assistant turns that have no reasoning at all; an explicit empty value is
 * accepted by the API and keeps the history replayable after compression/checkpoint restores.
 */
internal fun List<OpenAIMessage>.fillMissingReasoningContentForDeepSeek(
    toolsPresent: Boolean
): List<OpenAIMessage> {
    if (!toolsPresent) return this
    return map { message ->
        if (message is OpenAIMessage.Assistant && !message.toolCalls.isNullOrEmpty() && message.reasoningContent == null) {
            OpenAIMessage.Assistant(
                content = message.content,
                reasoningContent = "",
                audio = message.audio,
                name = message.name,
                refusal = message.refusal,
                toolCalls = message.toolCalls,
                annotations = message.annotations,
            )
        } else {
            message
        }
    }
}

/**
 * Drops `reasoning_content` from assistant turns that belong to a completed user turn.
 *
 * DeepSeek requires reasoning only inside the active tool loop of the current turn; replaying the
 * chains of thought of earlier turns inflates every request and breaks prefix caching. The boundary
 * is the last [OpenAIMessage.User], so reasoning of the current turn is left untouched.
 */
internal fun List<OpenAIMessage>.clearCompletedTurnReasoning(): List<OpenAIMessage> {
    val lastUserIndex = indexOfLast { it is OpenAIMessage.User }
    if (lastUserIndex <= 0) return this
    return mapIndexed { index, message ->
        if (index < lastUserIndex && message is OpenAIMessage.Assistant && message.reasoningContent != null) {
            OpenAIMessage.Assistant(
                content = message.content,
                reasoningContent = null,
                audio = message.audio,
                name = message.name,
                refusal = message.refusal,
                toolCalls = message.toolCalls,
                annotations = message.annotations,
            )
        } else {
            message
        }
    }
}

/** Gives streamed/non-streamed tool calls a stable id even when the provider omitted one. */
internal fun List<Message.Response>.withStableToolCallIds(): List<Message.Response> = map { response ->
    if (response is Message.Tool.Call && response.id.isNullOrBlank()) {
        Message.Tool.Call(
            id = UUID.randomUUID().toString(),
            tool = response.tool,
            content = response.content,
            metaInfo = response.metaInfo,
        )
    } else {
        response
    }
}

/**
 * Compact role/reasoning summary of a serialized request, logged when a provider rejects it. It
 * shows which assistant turn is missing `reasoning_content` without dumping the whole system prompt
 * or user content into the log.
 */
internal fun describeRequestMessages(request: String, json: Json): String = runCatching {
    val messages = json.parseToJsonElement(request).jsonObject["messages"]?.jsonArray
        ?: return@runCatching "unavailable"
    messages.joinToString(separator = " | ") { element ->
        val message = element.jsonObject
        val role = message["role"]?.jsonPrimitive?.contentOrNull ?: "?"
        val reasoning = message["reasoning_content"]?.jsonPrimitive?.contentOrNull
        val toolCalls = message["tool_calls"]?.jsonArray?.size ?: 0
        val reasoningInfo = if (reasoning == null) "absent" else "len=${reasoning.length}"
        "$role(reasoning=$reasoningInfo,calls=$toolCalls)"
    }
}.getOrDefault("unavailable")
