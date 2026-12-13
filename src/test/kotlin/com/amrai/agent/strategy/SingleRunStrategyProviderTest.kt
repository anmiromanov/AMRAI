package com.amrai.agent.strategy

import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import com.amrai.agent.normalizeToolArgumentsJson
import com.amrai.agent.tools.ReadTool
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class SingleRunStrategyProviderTest {

    @Test
    fun `extract assistant output prefers assistant text when available`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("Final answer", ResponseMetaInfo.Empty)
        )

        val actual = extractAssistantOutput(responses)

        assertThat(actual).isEqualTo("Final answer")
    }

    @Test
    fun `extract assistant output falls back to reasoning when assistant text is blank`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("", ResponseMetaInfo.Empty)
        )

        val actual = extractAssistantOutput(responses)

        assertThat(actual).isEqualTo("<think>Reasoning text</think>")
    }

    @Test
    fun `appendable responses keeps reasoning fallback for non google when assistant is blank`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("", ResponseMetaInfo.Empty)
        )

        val actual = appendableResponses(responses, LLMProvider.OpenAI)

        assertThat(actual)
            .singleElement()
            .isInstanceOf(Message.Reasoning::class.java)
    }

    @Test
    fun `appendable responses removes reasoning for non google when assistant has text`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("Final answer", ResponseMetaInfo.Empty)
        )

        val actual = appendableResponses(responses, LLMProvider.OpenAI)

        assertThat(actual)
            .singleElement()
            .isInstanceOf(Message.Assistant::class.java)
    }

    @Test
    fun `appendable responses keeps reasoning for google`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("Final answer", ResponseMetaInfo.Empty)
        )

        val actual = appendableResponses(responses, LLMProvider.Google)

        assertThat(actual.map { it::class.simpleName })
            .containsExactly("Assistant", "Reasoning")
    }

    @Test
    fun `appendable responses drops assistant text for google tool turns`() {
        val responses = listOf(
            Message.Reasoning(content = "Reasoning text", metaInfo = ResponseMetaInfo.Empty),
            Message.Assistant("I will inspect the file.", ResponseMetaInfo.Empty),
            Message.Tool.Call(
                id = "tool-1",
                tool = "Read",
                content = """{"path":"build.gradle.kts"}""",
                metaInfo = ResponseMetaInfo.Empty
            )
        )

        val actual = appendableResponses(responses, LLMProvider.Google)
        val toolCall = actual.filterIsInstance<Message.Tool.Call>().single()

        assertThat(actual.map { it::class.simpleName })
            .containsExactly("Reasoning", "Call")
        assertThat(toolCall.tool).isEqualTo("Read")
        assertThat(toolCall.content).isEqualTo("""{"path":"build.gradle.kts"}""")
    }

    @Test
    fun `normalize tool arguments unwraps string encoded json object`() {
        val actual = normalizeToolArgumentsJson("\"{\\\"file_path\\\":\\\"/tmp/fixture.txt\\\"}\"")

        assertThat(actual).isEqualTo("""{"file_path":"/tmp/fixture.txt"}""")
    }

    @Test
    fun `file content is detected in a prior user attachment with the same path`() {
        val content = longContent()
        val history = listOf(
            Message.User("```kt:/tmp/Fixture.kt\n$content\n```", RequestMetaInfo.Empty)
        )

        assertThat(isFileContentInHistory(history, content, "/tmp/Fixture.kt")).isTrue()
    }

    @Test
    fun `file content is not matched when the path differs`() {
        val content = longContent()
        val history = listOf(
            Message.User("```kt:/tmp/Other.kt\n$content\n```", RequestMetaInfo.Empty)
        )

        assertThat(isFileContentInHistory(history, content, "/tmp/Fixture.kt")).isFalse()
    }

    @Test
    fun `file content is detected in a full read tool result`() {
        val content = longContent()
        val numbered = content.lines()
            .mapIndexed { index, line -> "${index + 1}\t$line" }
            .joinToString("\n")
        val history = listOf(
            Message.Tool.Result(
                id = "read-1",
                tool = ReadTool.NAME,
                content = numbered,
                metaInfo = RequestMetaInfo.Empty
            )
        )

        assertThat(isFileContentInHistory(history, content, "/tmp/Fixture.kt")).isTrue()
    }

    @Test
    fun `changed file content is not matched against stale history`() {
        val oldContent = longContent()
        val newContent = longContent() + "\nclass Added"
        val history = listOf(
            Message.User("```kt:/tmp/Fixture.kt\n$oldContent\n```", RequestMetaInfo.Empty)
        )

        assertThat(isFileContentInHistory(history, newContent, "/tmp/Fixture.kt")).isFalse()
    }

    @Test
    fun `small file is deduplicated via its exact context block`() {
        val content = "fun a() = 1"
        val history = listOf(
            Message.User("```kt:/tmp/A.kt\n$content\n```", RequestMetaInfo.Empty)
        )

        assertThat(isFileContentInHistory(history, content, "/tmp/A.kt")).isTrue()
    }

    @Test
    fun `blank content is never deduplicated`() {
        val history = listOf(Message.User("```kt:/tmp/Empty.kt\n\n```", RequestMetaInfo.Empty))

        assertThat(isFileContentInHistory(history, "", "/tmp/Empty.kt")).isFalse()
    }

    private fun longContent(): String =
        (1..20).joinToString("\n") { "line $it: example payload for dedup" }
}
