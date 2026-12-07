package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.streaming.StreamFrame
import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange
import testsupport.http.exchange.StreamHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse

class CustomOpenAINonStreamingChatIntegrationTest : IntegrationTest() {

    fun testStreamingExecutionHandlesJsonResponseWhenBodyDisablesStream() {
        runBlocking {
            val settings = CustomServiceChatCompletionSettingsState().apply {
                url = System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
                headers.clear()
                body.clear()
                body["model"] = "custom-chat-model"
                body["stream"] = false
            }
            val client = CustomOpenAILLMClient.fromSettingsState("TEST_API_KEY", settings)
            val model = chatModel()
            val prompt = prompt("custom-openai-non-streaming") {
                user("Say hello")
            }

            expectCustomOpenAI(BasicHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/v1/chat/completions")
                assertThat(request.method).isEqualTo("POST")
                assertThat(request.body["stream"]).isEqualTo(false)
                ResponseEntity(
                    chatCompletionResponse(
                        model = "custom-chat-model",
                        content = "Hello from a non-streaming provider",
                        reasoningContent = null
                    )
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            assertThat(frames.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text })
                .isEqualTo("Hello from a non-streaming provider")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testStreamingExecutionHandlesReasoningAndToolCallsInJsonResponse() {
        runBlocking {
            val settings = CustomServiceChatCompletionSettingsState().apply {
                url = System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
                headers.clear()
                body.clear()
                body["model"] = "custom-chat-model"
                body["stream"] = "false"
            }
            val client = CustomOpenAILLMClient.fromSettingsState("TEST_API_KEY", settings)
            val model = chatModel()
            val prompt = prompt("custom-openai-non-streaming-tools") {
                user("Call the tool")
            }

            expectCustomOpenAI(BasicHttpExchange {
                ResponseEntity(
                    jsonMapResponse(
                        e("id", "chatcmpl-test-2"),
                        e("object", "chat.completion"),
                        e("created", 1),
                        e("model", "custom-chat-model"),
                        e(
                            "choices",
                            jsonArray(
                                jsonMap(
                                    e("index", 0),
                                    e("finish_reason", "tool_calls"),
                                    e(
                                        "message",
                                        jsonMap(
                                            e("role", "assistant"),
                                            e("content", ""),
                                            e("reasoning_content", "Thinking about the tool"),
                                            e(
                                                "tool_calls",
                                                jsonArray(
                                                    jsonMap(
                                                        e("id", "call_1"),
                                                        e("type", "function"),
                                                        e(
                                                            "function",
                                                            jsonMap(
                                                                e("name", "get_weather"),
                                                                e("arguments", "{\"city\":\"Moscow\"}")
                                                            )
                                                        )
                                                    )
                                                )
                                            )
                                        )
                                    )
                                )
                            )
                        ),
                        e(
                            "usage",
                            jsonMap(
                                e("prompt_tokens", 5),
                                e("completion_tokens", 7),
                                e("total_tokens", 12)
                            )
                        )
                    )
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            val reasoningText = frames.filterIsInstance<StreamFrame.ReasoningDelta>()
                .joinToString("") { it.text.orEmpty() }
            assertThat(reasoningText).isEqualTo("Thinking about the tool")
            val toolCalls = frames.filterIsInstance<StreamFrame.ToolCallComplete>()
            assertThat(toolCalls).singleElement().satisfies({ call ->
                assertThat(call.name).isEqualTo("get_weather")
                assertThat(call.content).isEqualTo("{\"city\":\"Moscow\"}")
            })
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testStreamingExecutionStillUsesSseWhenBodyEnablesStream() {
        runBlocking {
            val settings = CustomServiceChatCompletionSettingsState().apply {
                url = System.getProperty("customOpenAI.baseUrl") + "/v1/chat/completions"
                headers.clear()
                body.clear()
                body["model"] = "custom-chat-model"
                body["stream"] = true
            }
            val client = CustomOpenAILLMClient.fromSettingsState("TEST_API_KEY", settings)
            val model = chatModel()
            val prompt = prompt("custom-openai-streaming") {
                user("Say hello")
            }

            expectCustomOpenAI(StreamHttpExchange { request ->
                assertThat(request.body["stream"]).isEqualTo(true)
                listOf(
                    jsonMapResponse(
                        e("id", "chatcmpl-test-3"),
                        e("object", "chat.completion.chunk"),
                        e("created", 1),
                        e("model", "custom-chat-model"),
                        e(
                            "choices",
                            jsonArray(
                                jsonMap(
                                    e("index", 0),
                                    e("delta", jsonMap(e("content", "Hello ")))
                                )
                            )
                        )
                    ),
                    jsonMapResponse(
                        e("id", "chatcmpl-test-3"),
                        e("object", "chat.completion.chunk"),
                        e("created", 1),
                        e("model", "custom-chat-model"),
                        e(
                            "choices",
                            jsonArray(
                                jsonMap(
                                    e("index", 0),
                                    e("delta", jsonMap(e("content", "stream"))),
                                    e("finish_reason", "stop")
                                )
                            )
                        )
                    ),
                    "[DONE]"
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            assertThat(frames.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text })
                .isEqualTo("Hello stream")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    private fun chatModel(): LLModel = LLModel(
        id = "custom-chat-model",
        provider = CustomOpenAILLMClient.CustomOpenAI,
        capabilities = listOf(LLMCapability.Completion, LLMCapability.Tools),
        contextLength = 128_000,
        maxOutputTokens = 4_096
    )

    private fun chatCompletionResponse(
        model: String,
        content: String,
        reasoningContent: String?
    ): String {
        return jsonMapResponse(
            e("id", "chatcmpl-test-1"),
            e("object", "chat.completion"),
            e("created", 1),
            e("model", model),
            e(
                "choices",
                jsonArray(
                    jsonMap(
                        e("index", 0),
                        e("finish_reason", "stop"),
                        e(
                            "message",
                            jsonMap(
                                e("role", "assistant"),
                                e("content", content),
                                e("reasoning_content", reasoningContent)
                            )
                        )
                    )
                )
            ),
            e(
                "usage",
                jsonMap(
                    e("prompt_tokens", 3),
                    e("completion_tokens", 6),
                    e("total_tokens", 9)
                )
            )
        )
    }
}