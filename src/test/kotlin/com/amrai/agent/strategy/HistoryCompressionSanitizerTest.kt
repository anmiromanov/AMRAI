package com.amrai.agent.strategy

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

/**
 * After a history compression the reasoning of older turns is gone, so the remaining history must
 * not keep tool calls without their results — DeepSeek rejects such an invalid sequence with 400.
 */
class HistoryCompressionSanitizerTest {

    @Test
    fun `drops tool call turn whose result was lost by compression`() {
        val messages = listOf(
            user("Initial task"),
            compressionSummaryTurn(),
            user("Yes, proceed"),
            Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response()),
            user("Continue")
        )

        val cleaned = sanitizeCompressedHistory(messages)

        assertThat(cleaned.none { it is Message.Tool.Call }).isTrue()
        assertThat(cleaned.none { it is Message.Tool.Result }).isTrue()
        // The summary turn and the confirmation reply disappear; the facts are folded into the first
        // user message. Removing the dangling call does not shift the tail (the last message is a
        // user turn), so no continuation message is appended.
        assertThat(cleaned).hasSize(3)
        val mergedUser = cleaned.first() as Message.User
        assertThat(mergedUser.content).startsWith("Initial task").contains("The user asked to read a file.")
        assertThat((cleaned[1] as Message.User).content).isEqualTo("Yes, proceed")
        assertThat((cleaned[2] as Message.User).content).isEqualTo("Continue")
    }

    @Test
    fun `keeps complete tool pairs untouched`() {
        val call = Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response())
        val result = Message.Tool.Result(
            id = "call_1",
            tool = "Read",
            content = "file body",
            metaInfo = RequestMetaInfo.Empty
        )
        val messages = listOf(user("task"), call, result)

        val cleaned = sanitizeCompressedHistory(messages)

        assertThat(cleaned).hasSize(3)
        assertThat(cleaned[1]).isEqualTo(call)
        assertThat(cleaned[2]).isEqualTo(result)
    }

    @Test
    fun `drops orphan tool results without a matching call`() {
        val messages = listOf(
            user("task"),
            Message.Tool.Result(id = "call_x", tool = "Read", content = "body", metaInfo = RequestMetaInfo.Empty),
            Message.Assistant("answer", metaInfo = response())
        )

        val cleaned = sanitizeCompressedHistory(messages)

        assertThat(cleaned.none { it is Message.Tool.Result }).isTrue()
        assertThat(cleaned.map { it::class.simpleName }).containsExactly("User", "Assistant")
    }

    @Test
    fun `folds compression summary into the leading user message`() {
        val messages = listOf(
            user("Initial task"),
            compressionSummaryTurn("Facts about the earlier work."),
            user("Next step")
        )

        val cleaned = sanitizeCompressedHistory(messages)

        assertThat(cleaned).hasSize(2)
        val mergedUser = cleaned.first() as Message.User
        assertThat(mergedUser.content).contains("Facts about the earlier work.")
        assertThat((cleaned.last() as Message.User).content).isEqualTo("Next step")
    }

    @Test
    fun `appends a continuation when cleanup removes the trailing assistant turn`() {
        val messages = listOf(
            user("Initial task"),
            compressionSummaryTurn(),
            Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response())
        )

        val cleaned = sanitizeCompressedHistory(messages)

        assertThat(cleaned.last()).isInstanceOf(Message.User::class.java)
        assertThat((cleaned.last() as Message.User).content)
            .contains("Continue working on the task")
    }

    @Test
    fun `ensure no unanswered calls keeps complete pairs and the current user message`() {
        val messages = listOf(
            user("current task"),
            Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response()),
            Message.Tool.Result(id = "call_1", tool = "Read", content = "body", metaInfo = RequestMetaInfo.Empty),
            Message.Tool.Call(id = "call_2", tool = "Read", content = "{}", metaInfo = response()),
        )

        val cleaned = ensureNoUnansweredToolCalls(messages)

        assertThat(cleaned.map { it::class.simpleName })
            .containsExactly("User", "Call", "Result")
        assertThat((cleaned.first() as Message.User).content).isEqualTo("current task")
    }

    @Test
    fun `ensure no unanswered calls drops partial results of a dangling call`() {
        val messages = listOf(
            user("task"),
            Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response()),
            Message.Tool.Call(id = "call_2", tool = "Read", content = "{}", metaInfo = response()),
            Message.Tool.Result(id = "call_1", tool = "Read", content = "partial", metaInfo = RequestMetaInfo.Empty),
        )

        val cleaned = ensureNoUnansweredToolCalls(messages)

        assertThat(cleaned.none { it is Message.Tool.Call || it is Message.Tool.Result }).isTrue()
        assertThat(cleaned.single()).isInstanceOf(Message.User::class.java)
    }

    @Test
    fun `trim keeps system, opening user and recent complete turns within budget`() {
        val call = Message.Tool.Call(id = "call_1", tool = "Read", content = "{}", metaInfo = response())
        val result = Message.Tool.Result(id = "call_1", tool = "Read", content = "body", metaInfo = RequestMetaInfo.Empty)
        val messages = listOf(
            Message.System("instructions", RequestMetaInfo.Empty),
            user("initial task"),
            user("old turn"),
            call,
            result,
            user("current turn"),
        )

        val trimmed = trimHistoryToBudget(messages, maxTokens = 3) { it.size }

        assertThat(trimmed.first()).isInstanceOf(Message.System::class.java)
        assertThat((trimmed.last() as Message.User).content).isEqualTo("current turn")
        assertThat((trimmed[1] as Message.User).content).isEqualTo("initial task")
        assertThat(trimmed).hasSize(3)
    }

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)

    private fun response() = ResponseMetaInfo.Empty

    private fun compressionSummaryTurn(facts: String = "The user asked to read a file.") = Message.Assistant(
        "[CONTEXT RESTORATION INITIATED] <compressed_facts>$facts</compressed_facts>",
        metaInfo = response()
    )
}
