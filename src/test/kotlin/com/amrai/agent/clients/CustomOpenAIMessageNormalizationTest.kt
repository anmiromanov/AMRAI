package com.amrai.agent.clients

import ai.koog.prompt.executor.clients.openai.base.models.Content
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIFunction
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolCall
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class CustomOpenAIMessageNormalizationTest {

    @Test
    fun `merges reasoning assistant with following tool-call assistant into one message`() {
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val toolCall = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(
                    id = "call_1",
                    function = OpenAIFunction(name = "get_date", arguments = "")
                )
            )
        )

        val result = normalizeOpenAICompatibleMessages(listOf(reasoning, toolCall))

        val merged = result.single() as OpenAIMessage.Assistant
        assertThat(merged.content).isNull()
        assertThat(merged.reasoningContent).isEqualTo("thinking")
        assertThat(merged.toolCalls).hasSize(1)
        assertThat(merged.toolCalls!![0].id).isEqualTo("call_1")
        assertThat(merged.toolCalls!![0].function.name).isEqualTo("get_date")
        assertThat(merged.toolCalls!![0].function.arguments).isEqualTo("{}")
    }

    @Test
    fun `merges reasoning assistant with following content assistant keeping content intact`() {
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val answer = OpenAIMessage.Assistant(content = Content.Text("final answer"))

        val result = normalizeOpenAICompatibleMessages(listOf(reasoning, answer))

        val merged = result.single() as OpenAIMessage.Assistant
        assertThat(merged.content?.text()).isEqualTo("final answer")
        assertThat(merged.reasoningContent).isEqualTo("thinking")
    }

    @Test
    fun `merges content reasoning and tool-call assistants preserving real content`() {
        val preamble = OpenAIMessage.Assistant(content = Content.Text("Let me check."))
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val toolCall = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(
                    id = "call_2",
                    function = OpenAIFunction(name = "read_file", arguments = """{"path":"a.txt"}""")
                )
            )
        )

        val result = normalizeOpenAICompatibleMessages(listOf(preamble, reasoning, toolCall))

        val merged = result.single() as OpenAIMessage.Assistant
        assertThat(merged.content?.text()).isEqualTo("Let me check.")
        assertThat(merged.reasoningContent).isEqualTo("thinking")
        assertThat(merged.toolCalls!![0].id).isEqualTo("call_2")
        assertThat(merged.toolCalls!![0].function.arguments).isEqualTo("""{"path":"a.txt"}""")
    }

    @Test
    fun `coerces empty tool-call arguments to valid json object`() {
        val assistant = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(
                    id = "call_3",
                    function = OpenAIFunction(name = "tool", arguments = "")
                )
            )
        )

        val result = normalizeOpenAICompatibleMessages(listOf(assistant))

        val normalized = result.single() as OpenAIMessage.Assistant
        assertThat(normalized.toolCalls!![0].function.arguments).isEqualTo("{}")
    }

    @Test
    fun `injects type function into tool_calls and tools`() {
        val json = Json
        val body = """
            {
              "messages": [
                {"role": "assistant", "tool_calls": [
                  {"id": "c1", "function": {"name": "f", "arguments": "{}"}}
                ]}
              ],
              "tools": [
                {"function": {"name": "f"}}
              ]
            }
        """.trimIndent()

        val result = ensureToolCallTypes(body, json)
        val root = json.parseToJsonElement(result).jsonObject

        val toolCall = root.getValue("messages").jsonArray[0]
            .jsonObject.getValue("tool_calls").jsonArray[0].jsonObject
        assertThat(toolCall.getValue("type").jsonPrimitive.content).isEqualTo("function")

        val tool = root.getValue("tools").jsonArray[0].jsonObject
        assertThat(tool.getValue("type").jsonPrimitive.content).isEqualTo("function")
    }

    @Test
    fun `strips reasoning_content for deepseek-chat non-reasoner and ensures non-null content for tool_calls`() {
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val toolCall = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(
                    id = "call_ds",
                    function = OpenAIFunction(name = "read_file", arguments = """{"path":"test.kt"}""")
                )
            )
        )

        val result = normalizeOpenAICompatibleMessages(
            listOf(reasoning, toolCall),
            isDeepSeek = true,
            isReasoner = false
        )

        val merged = result.single() as OpenAIMessage.Assistant
        assertThat(merged.reasoningContent).isNull()
        assertThat(merged.content?.text()).isEqualTo("")
        assertThat(merged.toolCalls).hasSize(1)
        assertThat(merged.toolCalls!![0].id).isEqualTo("call_ds")
    }

    @Test
    fun `preserves reasoning_content for deepseek-reasoner`() {
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val answer = OpenAIMessage.Assistant(content = Content.Text("result"))

        val result = normalizeOpenAICompatibleMessages(
            listOf(reasoning, answer),
            isDeepSeek = true,
            isReasoner = true
        )

        val merged = result.single() as OpenAIMessage.Assistant
        assertThat(merged.reasoningContent).isEqualTo("thinking")
        assertThat(merged.content?.text()).isEqualTo("result")
    }

    @Test
    fun `extracts provider error message from deepseek json error body`() {
        val json = """{"error":{"message":"Model does not exist: deepseek-flash","type":"invalid_request_error","param":"model","code":"model_not_found"}}"""
        val message = extractProviderErrorMessage(json)
        assertThat(message).isEqualTo("Model does not exist: deepseek-flash")
    }

    @Test
    fun `identifies deepseek models and endpoints`() {
        assertThat(isDeepSeekModelOrEndpoint("deepseek-chat", null)).isTrue()
        assertThat(isDeepSeekModelOrEndpoint("deepseek-v4-pro", null)).isTrue()
        assertThat(isDeepSeekModelOrEndpoint("gpt-4o", "https://api.deepseek.com/chat/completions")).isTrue()
        assertThat(isDeepSeekModelOrEndpoint("gpt-4o", "https://api.openai.com/v1/chat/completions")).isFalse()

        assertThat(isDeepSeekReasonerModel("deepseek-reasoner")).isTrue()
        assertThat(isDeepSeekReasonerModel("deepseek-r1")).isTrue()
        assertThat(isDeepSeekReasonerModel("deepseek-chat")).isFalse()
    }

    @Test
    fun `sanitizes tool schema anyOf and required for deepseek`() {
        val json = Json
        val body = """
            {
              "tools": [
                {
                  "function": {
                    "name": "Read",
                    "description": "test",
                    "parameters": {
                      "type": "object",
                      "properties": {
                        "file_path": {"type": "string"},
                        "offset": {
                          "anyOf": [
                            {"description": "", "type": "null"},
                            {"description": "", "type": "integer"}
                          ]
                        }
                      },
                      "required": []
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val sanitized = ensureToolCallTypes(body, json, isDeepSeek = true)
        val root = json.parseToJsonElement(sanitized).jsonObject

        val tool = root.getValue("tools").jsonArray[0].jsonObject
        assertThat(tool.getValue("type").jsonPrimitive.content).isEqualTo("function")

        val params = tool.getValue("function").jsonObject.getValue("parameters").jsonObject
        assertThat(params.containsKey("required")).isFalse()

        val offset = params.getValue("properties").jsonObject.getValue("offset").jsonObject
        assertThat(offset.getValue("type").jsonPrimitive.content).isEqualTo("integer")
        assertThat(offset.containsKey("anyOf")).isFalse()
    }
}
