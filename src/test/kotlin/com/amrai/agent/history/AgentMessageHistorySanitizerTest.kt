package com.amrai.agent.history

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

/**
 * Restored checkpoint histories feed the next agent run; DeepSeek rejects a history where a tool
 * call has no matching result (or vice versa), so the sanitizer must drop unpaired turns while
 * keeping the reasoning of well-formed assistant turns intact.
 */
class AgentMessageHistorySanitizerTest {

    @Test
    fun `drops a tool call whose result was lost`() {
        val call = toolCall("call_1")
        val assistant = Message.Assistant("Done", metaInfo = response())

        val sanitized = AgentMessageHistorySanitizer.sanitizeForNewUserTurn(
            listOf(user("task"), call, assistant)
        )

        assertThat(sanitized).containsExactly(user("task"), assistant)
    }

    @Test
    fun `drops a tool result without a preceding call`() {
        val orphanResult = Message.Tool.Result(
            id = "call_x",
            tool = "Read",
            content = "stale body",
            metaInfo = RequestMetaInfo.Empty
        )
        val assistant = Message.Assistant("Done", metaInfo = response())

        val sanitized = AgentMessageHistorySanitizer.sanitizeForNewUserTurn(
            listOf(user("task"), orphanResult, assistant)
        )

        assertThat(sanitized).containsExactly(user("task"), assistant)
    }

    @Test
    fun `keeps complete tool pairs and reasoning untouched`() {
        val reasoning = Message.Reasoning(content = "I will read the file.", metaInfo = response())
        val call = toolCall("call_1")
        val result = toolResult("call_1")
        val answer = Message.Assistant("Done", metaInfo = response())
        val history = listOf(user("task"), reasoning, call, result, answer)

        val sanitized = AgentMessageHistorySanitizer.sanitizeForNewUserTurn(history)

        assertThat(sanitized).isEqualTo(history)
        assertThat(AgentMessageHistorySanitizer.isSafeForNewUserTurn(history)).isTrue()
    }

    @Test
    fun `matches a result to an anonymous call positionally`() {
        val call = toolCall(null)
        val result = Message.Tool.Result(
            id = null,
            tool = "Read",
            content = "body",
            metaInfo = RequestMetaInfo.Empty
        )
        val history = listOf(user("task"), call, result)

        val sanitized = AgentMessageHistorySanitizer.sanitizeForNewUserTurn(history)

        assertThat(sanitized).isEqualTo(history)
    }

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)

    private fun toolCall(id: String?) = Message.Tool.Call(
        id = id,
        tool = "Read",
        content = "{}",
        metaInfo = response()
    )

    private fun toolResult(id: String?) = Message.Tool.Result(
        id = id,
        tool = "Read",
        content = "body",
        metaInfo = RequestMetaInfo.Empty
    )

    private fun response() = ResponseMetaInfo.Empty
}