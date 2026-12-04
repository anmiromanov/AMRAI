package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import testsupport.IntegrationTest
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange
import testsupport.http.exchange.StreamHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse

class DeepSeekChatIntegrationTest : IntegrationTest() {

    fun testNonStreamingExecuteReturnsAssistantTextWithReasoning() {
        runBlocking {
            val client = deepSeekClient()
            val model = deepSeekModel()
            val prompt = prompt("deepseek-non-streaming") {
                user("Say hello")
            }

            expectDeepSeek(BasicHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/chat/completions")
                assertThat(request.method).isEqualTo("POST")
                assertThat(request.body["model"]).isEqualTo("deepseek-flash")
                assertThat(request.body).doesNotContainKey("model_id")
                @Suppress("UNCHECKED_CAST")
                assertThat(request.body["thinking"] as? Map<String, Any?>).contains(entry("type", "enabled"))
                assertThat(request.body["stream"]).isEqualTo(false)
                assertThat(request.body["reasoning_effort"]).isEqualTo("high")
                ResponseEntity(
                    chatCompletionResponse(
                        content = "Hello from DeepSeek",
                        reasoningContent = "Thinking..."
                    )
                )
            })

            val responses = client.execute(prompt, model, emptyList())

            val assistant = responses.filterIsInstance<ai.koog.prompt.message.Message.Assistant>()
            assertThat(assistant.map { it.content }).contains("Hello from DeepSeek")
            val reasoning = responses.filterIsInstance<ai.koog.prompt.message.Message.Reasoning>()
            assertThat(reasoning.map { it.content }).contains("Thinking...")
        }
    }

    fun testStreamingEmitsReasoningDeltasSeparatelyFromTextDeltas() {
        runBlocking {
            val client = deepSeekClient()
            val model = deepSeekModel()
            val prompt = prompt("deepseek-streaming-reasoning") {
                user("Say hello")
            }

            expectDeepSeek(StreamHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/chat/completions")
                assertThat(request.body["model"]).isEqualTo("deepseek-flash")
                assertThat(request.body).doesNotContainKey("model_id")
                assertThat(request.body["stream"]).isEqualTo(true)
                listOf(
                    streamChunk(delta = jsonMap(e("reasoning_content", "Thinking..."))),
                    streamChunk(delta = jsonMap(e("content", "Hello"))),
                    streamChunk(delta = jsonMap(), finishReason = "stop"),
                    "[DONE]"
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            val reasoningText = frames.filterIsInstance<StreamFrame.ReasoningDelta>()
                .joinToString("") { it.text.orEmpty() }
            assertThat(reasoningText).isEqualTo("Thinking...")
            assertThat(frames.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text })
                .isEqualTo("Hello")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testStreamingAccumulatesReasoningIntoASingleCompleteFrame() {
        runBlocking {
            val client = deepSeekClient()
            val model = deepSeekModel()
            val prompt = prompt("deepseek-streaming-reasoning-accumulated") {
                user("Think then answer")
            }

            expectDeepSeek(StreamHttpExchange {
                listOf(
                    streamChunk(delta = jsonMap(e("reasoning_content", "Step "))),
                    streamChunk(delta = jsonMap(e("reasoning_content", "one. "))),
                    streamChunk(delta = jsonMap(e("reasoning_content", "Step two."))),
                    streamChunk(delta = jsonMap(e("content", "Answer"))),
                    streamChunk(delta = jsonMap(), finishReason = "stop"),
                    "[DONE]"
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            val completions = frames.filterIsInstance<StreamFrame.ReasoningComplete>()
            assertThat(completions).singleElement().satisfies({ complete ->
                assertThat(complete.text.joinToString("")).isEqualTo("Step one. Step two.")
            })
            assertThat(frames.filterIsInstance<StreamFrame.ReasoningDelta>().joinToString("") { it.text.orEmpty() })
                .isEqualTo("Step one. Step two.")
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testStreamingEmitsToolCallFrames() {
        runBlocking {
            val client = deepSeekClient()
            val model = deepSeekModel()
            val prompt = prompt("deepseek-streaming-tool-call") {
                user("Read the file")
            }
            val arguments = """{"file_path":"/tmp/fixture.txt"}"""

            expectDeepSeek(StreamHttpExchange {
                listOf(
                    streamChunk(
                        delta = jsonMap(
                            e(
                                "tool_calls",
                                jsonArray(
                                    jsonMap(
                                        e("index", 0),
                                        e("id", "call_1"),
                                        e("type", "function"),
                                        e(
                                            "function",
                                            jsonMap(
                                                e("name", "read_file"),
                                                e("arguments", arguments)
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    ),
                    streamChunk(delta = jsonMap(), finishReason = "tool_calls"),
                    "[DONE]"
                )
            })

            val frames = client.executeStreaming(prompt, model, emptyList()).toList()

            val toolCalls = frames.filterIsInstance<StreamFrame.ToolCallComplete>()
            assertThat(toolCalls).singleElement().satisfies({ call ->
                assertThat(call.name).isEqualTo("read_file")
                assertThat(call.content).isEqualTo(arguments)
            })
            assertThat(frames.last()).isInstanceOf(StreamFrame.End::class.java)
        }
    }

    fun testModelsListsAvailableDeepSeekModels() {
        runBlocking {
            val client = deepSeekClient()

            expectDeepSeek(BasicHttpExchange { request ->
                assertThat(request.uri.path).isEqualTo("/models")
                assertThat(request.method).isEqualTo("GET")
                ResponseEntity(
                    jsonMapResponse(
                        e("object", "list"),
                        e(
                            "data",
                            jsonArray(
                                jsonMap(e("id", "deepseek-flash"), e("object", "model"), e("owned_by", "deepseek")),
                                jsonMap(e("id", "deepseek-v4-pro"), e("object", "model"), e("owned_by", "deepseek"))
                            )
                        )
                    )
                )
            })

            val models = client.models()

            assertThat(models.map { it.id }).containsExactly("deepseek-flash", "deepseek-v4-pro")
            assertThat(models.map { it.provider }).containsOnly(LLMProvider.DeepSeek)
        }
    }

    private fun deepSeekClient(): CodeGPTDeepSeekLLMClient = CodeGPTDeepSeekLLMClient(
        apiKey = "TEST_API_KEY",
        baseUrl = System.getProperty("deepseek.baseUrl"),
    )

    private fun deepSeekModel(): LLModel = LLModel(
        provider = LLMProvider.DeepSeek,
        id = "deepseek-flash",
        capabilities = listOf(
            LLMCapability.Temperature,
            LLMCapability.Completion,
            LLMCapability.Tools,
            LLMCapability.ToolChoice,
            LLMCapability.Schema.JSON.Basic,
            LLMCapability.MultipleChoices,
            LLMCapability.Thinking,
        ),
        contextLength = 1_000_000,
        maxOutputTokens = 32_768,
    )

    private fun streamChunk(
        delta: Map<String, Any?>,
        finishReason: String? = null
    ): String = jsonMapResponse(
        e("id", "chatcmpl-deepseek"),
        e("object", "chat.completion.chunk"),
        e("created", 1),
        e("model", "deepseek-flash"),
        e("system_fingerprint", ""),
        e(
            "choices",
            jsonArray(
                jsonMap(
                    e("index", 0),
                    e("delta", delta),
                    e("finish_reason", finishReason)
                )
            )
        )
    )

    private fun chatCompletionResponse(content: String, reasoningContent: String?): String = jsonMapResponse(
        e("id", "chatcmpl-deepseek"),
        e("object", "chat.completion"),
        e("created", 1),
        e("model", "deepseek-flash"),
        e("system_fingerprint", ""),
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
