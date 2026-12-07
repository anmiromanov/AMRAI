package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.streaming.StreamFrame
import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.exchange.StreamHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse

/**
 * Verifies that malformed or prefixed SSE chunks are skipped instead of aborting the stream,
 * so valid deltas are still delivered to the agent.
 */
class SseChunkToleranceIntegrationTest : IntegrationTest() {

    fun testInvalidJsonChunkDoesNotAbortDeepSeekStream() {
        runBlocking {
            val client = CodeGPTDeepSeekLLMClient(
                apiKey = "TEST_API_KEY",
                baseUrl = System.getProperty("deepseek.baseUrl"),
            )
            val model = LLModel(
                provider = LLMProvider.DeepSeek,
                id = "deepseek-flash",
                capabilities = listOf(LLMCapability.Completion),
            )
            val prompt = prompt("deepseek-invalid-chunk") { user("Say hello") }

            expectDeepSeek(StreamHttpExchange {
                listOf(
                    deepSeekChunk(content = "Hello"),
                    "{ this is not valid json",
                    deepSeekChunk(content = " world"),
                    deepSeekChunk(finishReason = "stop"),
                    "[DONE]",
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            assertThat(frames.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text })
                .isEqualTo("Hello world")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testPrefixedAndInvalidChunksDoNotAbortCustomOpenAIStream() {
        runBlocking {
            val settings = CustomServiceChatCompletionSettingsState().apply {
                url = System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
                headers.clear()
                body.clear()
                body["model"] = "custom-chat-model"
                body["stream"] = true
            }
            val client = CustomOpenAILLMClient.fromSettingsState("TEST_API_KEY", settings)
            val model = LLModel(
                provider = CustomOpenAILLMClient.CustomOpenAI,
                id = "custom-chat-model",
                capabilities = listOf(LLMCapability.Completion),
            )
            val prompt = prompt("custom-openai-invalid-chunk") { user("Say hello") }

            expectCustomOpenAI(StreamHttpExchange {
                listOf(
                    customChunk(content = "Hello "),
                    "{ this is not valid json",
                    // The mock server adds its own `data: ` prefix, so the decoder receives a
                    // payload that also starts with `data:` and must strip it.
                    "data: " + customChunk(content = "from a prefixed chunk "),
                    customChunk(content = "world", finishReason = "stop"),
                    "[DONE]",
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            assertThat(frames.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text })
                .isEqualTo("Hello from a prefixed chunk world")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testNormalizeStreamingPayloadStripsSsePrefixesAndDone() {
        assertThat(normalizeStreamingPayload(null)).isNull()
        assertThat(normalizeStreamingPayload("   ")).isNull()
        assertThat(normalizeStreamingPayload("[DONE]")).isNull()
        assertThat(normalizeStreamingPayload("data: [DONE]")).isNull()
        assertThat(normalizeStreamingPayload("""data: {"a":1}""")).isEqualTo("""{"a":1}""")
        assertThat(normalizeStreamingPayload("""data:{"a":1}""")).isEqualTo("""{"a":1}""")
        assertThat(normalizeStreamingPayload("""event: message
            |data: {"a":1}""".trimMargin())).isEqualTo("""{"a":1}""")
    }

    private fun deepSeekChunk(content: String? = null, finishReason: String? = null): String =
        jsonMapResponse(
            e("id", "chatcmpl-deepseek"),
            e("object", "chat.completion.chunk"),
            e("created", 1),
            e("model", "deepseek-flash"),
            e(
                "choices",
                jsonArray(
                    jsonMap(
                        e("index", 0),
                        e("delta", jsonMap(e("content", content))),
                        e("finish_reason", finishReason),
                    )
                )
            ),
        )

    private fun customChunk(content: String, finishReason: String? = null): String =
        jsonMapResponse(
            e("id", "chatcmpl-custom"),
            e("object", "chat.completion.chunk"),
            e("created", 1),
            e("model", "custom-chat-model"),
            e(
                "choices",
                jsonArray(
                    jsonMap(
                        e("index", 0),
                        e("delta", jsonMap(e("content", content))),
                        e("finish_reason", finishReason),
                    )
                )
            ),
        )
}
