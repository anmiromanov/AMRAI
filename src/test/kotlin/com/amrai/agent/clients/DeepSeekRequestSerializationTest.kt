package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.executor.clients.openai.base.models.Content
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIFunction
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.executor.clients.openai.base.models.OpenAITool
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolCall
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIToolFunction
import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.configuration.ReasoningEffortLevel
import io.ktor.client.plugins.sse.SSEClientException
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.createErrorResponse

class DeepSeekRequestSerializationTest : IntegrationTest() {

    private val json = Json

    private fun parse(body: String) = json.parseToJsonElement(body).jsonObject

    private fun messagesOf(body: String) = parse(body).getValue("messages").jsonArray.map { it.jsonObject }

    fun test01sendsthinkingenabledandreasoningeffortattoplevelbydefault() {
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(OpenAIMessage.User(content = Content.Text("hello")))
        )
        val root = parse(body)

        val thinking = root.getValue("thinking").jsonObject
        assertThat(thinking.getValue("type").jsonPrimitive.content).isEqualTo("enabled")
        assertThat(root.getValue("reasoning_effort").jsonPrimitive.content).isEqualTo("high")
        assertThat(root.containsKey("additionalProperties")).isFalse()
    }

    fun test02sendstheselectedmodelidasthewiremodelfield() {
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                modelId = "deepseek-v4-pro"
            )
        )

        assertThat(root.getValue("model").jsonPrimitive.content).isEqualTo("deepseek-v4-pro")
        // The snake_case naming strategy must not leak the fallback property names.
        assertThat(root.containsKey("model_id")).isFalse()
        assertThat(root.containsKey("is_stream")).isFalse()
    }

    fun test03sendsmodelonstreamingrequestsaswell() {
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                modelId = "deepseek-reasoner",
                stream = true
            )
        )

        assertThat(root.getValue("model").jsonPrimitive.content).isEqualTo("deepseek-reasoner")
        assertThat(root.getValue("stream").jsonPrimitive.boolean).isTrue()
        assertThat(root.containsKey("is_stream")).isFalse()
    }

    fun test04sendsstreamflagassnakecasefieldonnonstreamingrequests() {
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                stream = false
            )
        )

        assertThat(root.getValue("stream").jsonPrimitive.boolean).isFalse()
        assertThat(root.containsKey("is_stream")).isFalse()
    }

    fun test05keepsmodelwhenreasoningcontrolsareflattenednexttoit() {
        val params = LLMParams(
            temperature = 0.3,
            maxTokens = 256,
            additionalProperties = mapOf("custom_flag" to JsonPrimitive(true))
        )
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                params = params,
                modelId = "deepseek-flash"
            )
        )

        assertThat(root.getValue("model").jsonPrimitive.content).isEqualTo("deepseek-flash")
        assertThat(root.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("enabled")
        assertThat(root.getValue("reasoning_effort").jsonPrimitive.content).isEqualTo("high")
        assertThat(root.getValue("custom_flag").jsonPrimitive.boolean).isTrue()
        assertThat(root.getValue("temperature").jsonPrimitive.double).isEqualTo(0.3)
        assertThat(root.getValue("max_tokens").jsonPrimitive.int).isEqualTo(256)
        assertThat(root.containsKey("maxTokens")).isFalse()
        assertThat(root.containsKey("additionalProperties")).isFalse()
    }
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

    fun test06requestdtoserializesmodelandstreamthroughitsserializer() {
        val request = ReasoningAwareChatCompletionRequest(
            messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
            modelId = "deepseek-flash",
            isStream = true,
            additionalProperties = mapOf(
                "thinking" to buildJsonObject { put("type", JsonPrimitive("enabled")) }
            )
        )
        // Mirrors the json instance used by Koog's AbstractOpenAILLMClient.
        val koogJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            explicitNulls = false
            namingStrategy = kotlinx.serialization.json.JsonNamingStrategy.SnakeCase
        }

        val root = koogJson
            .parseToJsonElement(koogJson.encodeToString(ReasoningAwareChatCompletionRequestSerializer, request))
            .jsonObject

        assertThat(root.getValue("model").jsonPrimitive.content).isEqualTo("deepseek-flash")
        assertThat(root.getValue("stream").jsonPrimitive.boolean).isTrue()
        assertThat(root.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("enabled")
        assertThat(root.keys).doesNotContain("model_id", "is_stream", "additionalProperties")
    }

    fun test07ensureToolCallTypesrestoresamissingmodelfield() {
        val body = """{"messages":[],"stream":true}"""

        val restored = ensureToolCallTypes(
            body,
            Json,
            isDeepSeek = true,
            requiredStringFields = mapOf("model" to "deepseek-flash")
        )
        val root = parse(restored)

        assertThat(root.getValue("model").jsonPrimitive.content).isEqualTo("deepseek-flash")
    }

    fun test08ensureToolCallTypesdoesnotoverrideanexistingmodelfield() {
        val body = """{"messages":[],"model":"custom-model"}"""

        val result = ensureToolCallTypes(
            body,
            Json,
            isDeepSeek = true,
            requiredStringFields = mapOf("model" to "deepseek-flash")
        )

        assertThat(parse(result).getValue("model").jsonPrimitive.content).isEqualTo("custom-model")
    }

    fun test09customadditionalpropertiesaremergedwiththinkingcontrols() {
        val params = LLMParams(
            additionalProperties = mapOf("custom_flag" to JsonPrimitive(true))
        )
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
            params = params
        )
        val root = parse(body)

        assertThat(root.getValue("custom_flag").jsonPrimitive.boolean).isTrue()
        assertThat(root.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("enabled")
        assertThat(root.getValue("reasoning_effort").jsonPrimitive.content).isEqualTo("high")
        assertThat(root.containsKey("additionalProperties")).isFalse()
    }

    fun test10preservesreasoningcontentofassistantturnsforreasoningmodels() {
        val reasoning = OpenAIMessage.Assistant(
            content = Content.Text("thinking"),
            reasoningContent = "thinking"
        )
        val toolCall = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
            )
        )
        val toolResult = OpenAIMessage.Tool(content = Content.Text("file contents"), toolCallId = "call_1")

        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(
                OpenAIMessage.User(content = Content.Text("read the file")),
                reasoning,
                toolCall,
                toolResult
            ),
            modelId = "deepseek-v4-pro"
        )
        val messages = messagesOf(body)

        val assistant = messages.first { it.getValue("role").jsonPrimitive.content == "assistant" }
        assertThat(assistant.getValue("reasoning_content").jsonPrimitive.content).isEqualTo("thinking")
        assertThat(assistant.getValue("content").jsonPrimitive.content).isEmpty()
        assertThat(assistant.getValue("tool_calls").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content)
            .isEqualTo("call_1")
    }

    fun test11keepsreasoningcontentofeveryassistantturninamultisteptoolloop() {
        val toolCall1 = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = """{"path":"a.txt"}"""))
            )
        )
        val toolCall2 = OpenAIMessage.Assistant(
            reasoningContent = "Second thought",
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(id = "call_2", function = OpenAIFunction(name = "search", arguments = """{"q":"x"}"""))
            )
        )
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(content = Content.Text("First thought"), reasoningContent = "First thought"),
            toolCall1,
            OpenAIMessage.Tool(content = Content.Text("file body"), toolCallId = "call_1"),
            toolCall2,
            OpenAIMessage.Tool(content = Content.Text("search body"), toolCallId = "call_2"),
            OpenAIMessage.Assistant(content = Content.Text("Final answer"), reasoningContent = "Third thought")
        )

        val assistants = messagesOf(CodeGPTDeepSeekLLMClient.buildChatRequestBody(messages, modelId = "deepseek-v4-pro"))
            .filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(3)
        assertThat(assistants.map { it.getValue("reasoning_content").jsonPrimitive.content })
            .containsExactly("First thought", "Second thought", "Third thought")
        assertThat(assistants[0].getValue("tool_calls").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content)
            .isEqualTo("call_1")
        assertThat(assistants[1].getValue("tool_calls").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content)
            .isEqualTo("call_2")
    }

    fun test12doesnotaddreasoningcontenttoassistantturnthathadnone() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("hi")),
            OpenAIMessage.Assistant(content = Content.Text("plain answer"))
        )

        val assistant = messagesOf(CodeGPTDeepSeekLLMClient.buildChatRequestBody(messages, modelId = "deepseek-v4-pro"))
            .single { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistant.containsKey("reasoning_content")).isFalse()
        assertThat(assistant.getValue("content").jsonPrimitive.content).isEqualTo("plain answer")
    }

    fun test13dropstoolcallturnwhoseresultismissing() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(
                content = null,
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
                )
            )
        )

        val serialized = messagesOf(CodeGPTDeepSeekLLMClient.buildChatRequestBody(messages, modelId = "deepseek-v4-pro"))

        assertThat(serialized.map { it.getValue("role").jsonPrimitive.content }).containsExactly("user")
    }

    fun test14keepsacompletetoolcallandresultpair() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(
                content = null,
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}")),
                    OpenAIToolCall(id = "call_2", function = OpenAIFunction(name = "search", arguments = "{}"))
                )
            ),
            OpenAIMessage.Tool(content = Content.Text("body 1"), toolCallId = "call_1"),
            OpenAIMessage.Tool(content = Content.Text("body 2"), toolCallId = "call_2")
        )

        val serialized = messagesOf(CodeGPTDeepSeekLLMClient.buildChatRequestBody(messages, modelId = "deepseek-v4-pro"))

        assertThat(serialized.map { it.getValue("role").jsonPrimitive.content })
            .containsExactly("user", "assistant", "tool", "tool")
        assertThat(serialized.filter { it.getValue("role").jsonPrimitive.content == "tool" }
            .map { it.getValue("tool_call_id").jsonPrimitive.content })
            .containsExactly("call_1", "call_2")
    }

    fun test15sanitizesnulltypedparametersandwideunionsfordeepseektools() {
        val parameters = buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "label",
                        buildJsonObject {
                            put("type", JsonPrimitive("null"))
                        }
                    )
                    put(
                        "nullable",
                        buildJsonObject {
                            put(
                                "anyOf",
                                JsonArray(
                                    listOf(
                                        buildJsonObject { put("type", JsonPrimitive("null")) },
                                        buildJsonObject { put("type", JsonPrimitive("string")) }
                                    )
                                )
                            )
                        }
                    )
                    put(
                        "wide",
                        buildJsonObject {
                            put(
                                "anyOf",
                                JsonArray(
                                    listOf(
                                        buildJsonObject { put("type", JsonPrimitive("integer")) },
                                        buildJsonObject { put("type", JsonPrimitive("string")) },
                                        buildJsonObject { put("type", JsonPrimitive("boolean")) }
                                    )
                                )
                            )
                        }
                    )
                    put(
                        "empty",
                        buildJsonObject {
                            put("type", JsonPrimitive("object"))
                            put("properties", buildJsonObject { })
                            put("required", JsonArray(emptyList()))
                        }
                    )
                }
            )
        }
        val body = buildJsonObject {
            put(
                "tools",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put(
                                "function",
                                buildJsonObject {
                                    put("name", JsonPrimitive("demo"))
                                    put("parameters", parameters)
                                }
                            )
                        }
                    )
                )
            )
        }

        val sanitized = ensureToolCallTypes(body.toString(), Json, isDeepSeek = true)
        val properties = parse(sanitized)
            .getValue("tools").jsonArray.single().jsonObject
            .getValue("function").jsonObject
            .getValue("parameters").jsonObject
            .getValue("properties").jsonObject

        assertThat(properties.getValue("label").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("string")
        assertThat(properties.getValue("nullable").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("string")
        assertThat(properties.getValue("wide").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("integer")
        val empty = properties.getValue("empty").jsonObject
        assertThat(empty.containsKey("properties")).isFalse()
        assertThat(empty.containsKey("required")).isFalse()
    }

    fun test16collapsesnullableanyOfwhosenullbranchcomessecond() {
        val parameters = buildJsonObject {
            put("type", JsonPrimitive("object"))
            put(
                "properties",
                buildJsonObject {
                    put(
                        "offset",
                        buildJsonObject {
                            put(
                                "anyOf",
                                JsonArray(
                                    listOf(
                                        buildJsonObject {
                                            put("description", JsonPrimitive(""))
                                            put("type", JsonPrimitive("integer"))
                                        },
                                        buildJsonObject { put("type", JsonPrimitive("null")) }
                                    )
                                )
                            )
                        }
                    )
                }
            )
        }
        val body = """{"tools":[{"function":{"name":"demo","parameters":$parameters}}]}"""

        val sanitized = ensureToolCallTypes(body, Json, isDeepSeek = true)
        val offset = parse(sanitized)
            .getValue("tools").jsonArray.single().jsonObject
            .getValue("function").jsonObject
            .getValue("parameters").jsonObject
            .getValue("properties").jsonObject
            .getValue("offset").jsonObject

        assertThat(offset.getValue("type").jsonPrimitive.content).isEqualTo("integer")
        assertThat(offset.containsKey("anyOf")).isFalse()
        assertThat(offset.containsKey("description")).isFalse()
    }

    fun test17dropsdanglingtoolresultsthathavenomatchingcall() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            // A history restore lost the assistant turn that carried `call_1`.
            OpenAIMessage.Tool(content = Content.Text("orphan result"), toolCallId = "call_1"),
            OpenAIMessage.Assistant(content = Content.Text("final answer"))
        )

        val serialized = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(messages, modelId = "deepseek-v4-pro")
        )

        assertThat(serialized.map { it.getValue("role").jsonPrimitive.content })
            .containsExactly("user", "assistant")
    }

    fun test18extractDetailedErrorMessageusesthebodycapturedforanSSE400() {
        val response = createErrorResponse(HttpStatusCode.BadRequest)
        HttpClientProvider.recordFailedResponseBody(
            response,
            """{"error":{"message":"Missing reasoning_content in assistant message"}}"""
        )

        val sseException = SSEClientException(
            response,
            message = "Expected status code 200 but was 400"
        )
        val koogException = KoogHttpClientException(
            clientName = "DeepSeekLLMClient",
            statusCode = 400,
            message = sseException.message,
            cause = sseException
        )

        val message = extractDetailedErrorMessage(
            LLMClientException(clientName = "DeepSeekLLMClient", message = "Failed", cause = koogException)
        )

        assertThat(message)
            .isEqualTo("Provider error (HTTP 400): Missing reasoning_content in assistant message")
    }

    fun test19extractDetailedErrorMessagefallsbacktostreamingerrorwithoutacapturedbody() {
        val response = createErrorResponse(HttpStatusCode.BadRequest)
        val sseException = SSEClientException(
            response,
            message = "Expected status code 200 but was 400"
        )
        val koogException = KoogHttpClientException(
            clientName = "DeepSeekLLMClient",
            statusCode = 400,
            message = sseException.message,
            cause = sseException
        )

        val message = extractDetailedErrorMessage(koogException)

        assertThat(message).isEqualTo("Streaming error (HTTP 400): Expected status code 200 but was 400")
    }

    fun test20promptmappingkeepsreasoningoftoolturnsandfinalanswerseparate() {
        val responseMeta = ResponseMetaInfo.Empty
        val requestMeta = RequestMetaInfo.Empty
        val prompt = ai.koog.prompt.dsl.prompt("test") {
            user("do the task")
            message(Message.Reasoning(content = "First thought", metaInfo = responseMeta))
            message(
                Message.Tool.Call(
                    id = "call_1",
                    tool = "read_file",
                    content = """{"path":"a.txt"}""",
                    metaInfo = responseMeta
                )
            )
            message(Message.Tool.Result(id = "call_1", tool = "read_file", content = "body", metaInfo = requestMeta))
            message(Message.Reasoning(content = "Second thought", metaInfo = responseMeta))
            message(
                Message.Tool.Call(
                    id = "call_2",
                    tool = "search",
                    content = """{"q":"x"}""",
                    metaInfo = responseMeta
                )
            )
            message(Message.Tool.Result(id = "call_2", tool = "search", content = "hits", metaInfo = requestMeta))
            message(Message.Reasoning(content = "Final thought", metaInfo = responseMeta))
            message(Message.Assistant(content = "Done", metaInfo = responseMeta))
        }

        val assistants = messagesOf(CodeGPTDeepSeekLLMClient.buildPromptRequestBody(prompt))
            .filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(3)
        assertThat(assistants.map { it.getValue("reasoning_content").jsonPrimitive.content })
            .containsExactly("First thought", "Second thought", "Final thought")
        assertThat(assistants[0].getValue("tool_calls").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content)
            .isEqualTo("call_1")
        assertThat(assistants[2].getValue("content").jsonPrimitive.content).isEqualTo("Done")
    }

    fun test21mergesconsecutiveusermessagesintoasingleturn() {
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(
                OpenAIMessage.User(content = Content.Text("first")),
                OpenAIMessage.User(content = Content.Text("second"))
            )
        )
        val messages = messagesOf(body)

        assertThat(messages).hasSize(1)
        assertThat(messages.single().getValue("role").jsonPrimitive.content).isEqualTo("user")
        assertThat(messages.single().getValue("content").jsonPrimitive.content).isEqualTo("first\n\nsecond")
    }

    fun test22assistanttoolcallturngetsnonullcontent() {
        val toolResult = OpenAIMessage.Tool(content = Content.Text("today"), toolCallId = "call_1")
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(
                OpenAIMessage.User(content = Content.Text("call a tool")),
                OpenAIMessage.Assistant(
                    content = null,
                    toolCalls = listOf(
                        OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "get_date", arguments = "{}"))
                    )
                ),
                toolResult
            ),
            modelId = "deepseek-v4-pro"
        )
        val assistant = messagesOf(body)
            .first { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistant.containsKey("content")).isTrue()
        assertThat(assistant.getValue("content").jsonPrimitive.content).isEmpty()
    }

    fun test23mapsjsonschematojson_objectresponseformat() {
        val params = LLMParams(
            schema = LLMParams.Schema.JSON.Basic(
                name = "answer",
                schema = buildJsonObject { put("type", JsonPrimitive("object")) }
            )
        )
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(OpenAIMessage.User(content = Content.Text("give json"))),
            params = params
        )
        val responseFormat = parse(body).getValue("response_format").jsonObject

        assertThat(responseFormat.getValue("type").jsonPrimitive.content).isEqualTo("json_object")
        assertThat(responseFormat.containsKey("json_schema")).isFalse()
    }

    fun test24omitstoolswhennoneareprovided() {
        val withoutTools = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hi")))
            )
        )
        val withEmptyTools = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hi"))),
                tools = emptyList()
            )
        )

        assertThat(withoutTools.containsKey("tools")).isFalse()
        assertThat(withEmptyTools.containsKey("tools")).isFalse()
    }

    fun test25sendstoolswhenprovided() {
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "get_date",
                    description = "Returns today's date",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )
        val body = CodeGPTDeepSeekLLMClient.buildChatRequestBody(
            messages = listOf(OpenAIMessage.User(content = Content.Text("hi"))),
            tools = tools
        )
        val serializedTool = parse(body).getValue("tools").jsonArray.single().jsonObject

        assertThat(serializedTool.getValue("type").jsonPrimitive.content).isEqualTo("function")
        assertThat(serializedTool.getValue("function").jsonObject.getValue("name").jsonPrimitive.content)
            .isEqualTo("get_date")
    }

    fun test26disablingthinkingkeepsonlythedisabledtypewithoutreasoningeffort() {
        val properties = CodeGPTDeepSeekLLMClient.deepSeekThinkingProperties(thinkingEnabled = false)

        assertThat(properties).isNotNull()
        val thinking = properties!!.getValue("thinking").jsonObject
        assertThat(thinking.getValue("type").jsonPrimitive.content).isEqualTo("disabled")
        assertThat(properties.containsKey("reasoning_effort")).isFalse()
    }

    fun test32configuredreasoninglevelsareserializedasreasoningeffort() {
        listOf(
            ReasoningEffortLevel.DEFAULT to "high",
            ReasoningEffortLevel.LOW to "low",
            ReasoningEffortLevel.MEDIUM to "medium",
            ReasoningEffortLevel.HIGH to "high",
        ).forEach { (level, expectedEffort) ->
            val root = parse(
                CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                    messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                    modelId = "deepseek-v4-pro",
                    reasoningEffortLevel = level,
                )
            )

            assertThat(root.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
                .`as`("thinking type for $level")
                .isEqualTo("enabled")
            assertThat(root.getValue("reasoning_effort").jsonPrimitive.content)
                .`as`("reasoning_effort for $level")
                .isEqualTo(expectedEffort)
        }
    }

    fun test33offleveldisablesthinkingwithoutreasoningeffort() {
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                modelId = "deepseek-v4-pro",
                reasoningEffortLevel = ReasoningEffortLevel.OFF,
            )
        )

        assertThat(root.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            .isEqualTo("disabled")
        assertThat(root.containsKey("reasoning_effort")).isFalse()
    }

    fun test34nonreasonermodeldoesnotreceiveanythinkingcontrols() {
        val root = parse(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                modelId = "deepseek-chat",
            )
        )

        assertThat(root.containsKey("thinking")).isFalse()
        assertThat(root.containsKey("reasoning_effort")).isFalse()
    }

    fun test35configuredsettingdrivesserializedreasoningeffort() {
        val state = ConfigurationSettings.getState()
        val previous = state.reasoningEffort
        try {
            state.reasoningEffort = ReasoningEffortLevel.LOW

            val root = parse(
                CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                    messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                    modelId = "deepseek-v4-pro",
                )
            )

            assertThat(root.getValue("reasoning_effort").jsonPrimitive.content).isEqualTo("low")
        } finally {
            state.reasoningEffort = previous
        }
    }

    fun test36updatingglobalreasoningeffortpersistsandisusedbyrequests() {
        val previous = ConfigurationSettings.getState().reasoningEffort
        try {
            ConfigurationSettings.setReasoningEffort(ReasoningEffortLevel.HIGH)

            assertThat(ConfigurationSettings.getState().reasoningEffort)
                .isEqualTo(ReasoningEffortLevel.HIGH)

            val root = parse(
                CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                    messages = listOf(OpenAIMessage.User(content = Content.Text("hello"))),
                    modelId = "deepseek-v4-pro",
                )
            )

            assertThat(root.getValue("reasoning_effort").jsonPrimitive.content).isEqualTo("high")
        } finally {
            ConfigurationSettings.setReasoningEffort(previous)
        }
    }

    fun test30keepsnonemptyreasoningcontentwhentoolsarepresent() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(
                content = Content.Text("I'll call a tool"),
                reasoningContent = "I need today's date.",
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "get_date", arguments = "{}"))
                )
            ),
            OpenAIMessage.Tool(content = Content.Text("today"), toolCallId = "call_1")
        )
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "get_date",
                    description = "Returns today's date",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistant = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = messages,
                tools = tools,
                modelId = "deepseek-v4-pro"
            )
        ).single { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistant.getValue("reasoning_content").jsonPrimitive.content)
            .isEqualTo("I need today's date.")
        assertThat(assistant.getValue("tool_calls").jsonArray).hasSize(1)
    }

    fun test28fillsmissingreasoningcontentwhentoolsarepresent() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            // An assistant turn that was restored without reasoning (e.g. from an old checkpoint).
            OpenAIMessage.Assistant(content = Content.Text("plain answer")),
            OpenAIMessage.Assistant(
                content = null,
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "get_date", arguments = "{}"))
                )
            ),
            OpenAIMessage.Tool(content = Content.Text("today"), toolCallId = "call_1")
        )
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "get_date",
                    description = "Returns today's date",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistants = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = messages,
                tools = tools,
                modelId = "deepseek-v4-pro"
            )
        ).filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(1)
        assertThat(assistants.single().containsKey("reasoning_content")).isTrue()
        assertThat(assistants.single().getValue("reasoning_content").jsonPrimitive.content).isEmpty()
    }

    fun test29keepsemptyreasoningcontentexplicitlyreturnedbythemodel() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(
                content = Content.Text("I'll call a tool"),
                reasoningContent = "",
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "get_date", arguments = "{}"))
                )
            ),
            OpenAIMessage.Tool(content = Content.Text("today"), toolCallId = "call_1")
        )
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "get_date",
                    description = "Returns today's date",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistant = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = messages,
                tools = tools,
                modelId = "deepseek-v4-pro"
            )
        ).single { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistant.getValue("reasoning_content").jsonPrimitive.content).isEmpty()
    }

    fun test27keepsreasoningforassistanttextturnwithparalleltoolcalls() {
        val responseMeta = ResponseMetaInfo.Empty
        val requestMeta = RequestMetaInfo.Empty
        val prompt = prompt("parallel-tools") {
            system("You are an agent")
            user("Inspect the repository")
            message(Message.Assistant("I'll start by inspecting the repository.", responseMeta))
            message(Message.Reasoning(content = "Let me check the git status and the current diff.", metaInfo = responseMeta))
            message(Message.Tool.Call(id = "call_1", tool = "Bash", content = """{"command":"git status"}""", metaInfo = responseMeta))
            message(Message.Tool.Call(id = "call_2", tool = "Bash", content = """{"command":"git diff"}""", metaInfo = responseMeta))
            message(Message.Tool.Result(id = "call_1", tool = "Bash", content = "clean", metaInfo = requestMeta))
            message(Message.Tool.Result(id = "call_2", tool = "Bash", content = "diff body", metaInfo = requestMeta))
        }

        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "Bash",
                    description = "Runs a shell command",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )
        val assistants = messagesOf(
            CodeGPTDeepSeekLLMClient.buildPromptRequestBody(prompt, tools = tools)
        ).filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(1)
        val assistant = assistants.single()
        assertThat(assistant.getValue("reasoning_content").jsonPrimitive.content)
            .isEqualTo("Let me check the git status and the current diff.")
        assertThat(assistant.getValue("content").jsonPrimitive.content)
            .isEqualTo("I'll start by inspecting the repository.")
        assertThat(assistant.getValue("tool_calls").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
            .containsExactly("call_1", "call_2")
    }

    fun test31recordedFailedResponseBodyisconsumedafterthefirstread() {
        val response = createErrorResponse(HttpStatusCode.BadRequest)
        HttpClientProvider.recordFailedResponseBody(response, """{"error":{"message":"boom"}}""")

        assertThat(HttpClientProvider.recordedFailedResponseBody(response))
            .isEqualTo("""{"error":{"message":"boom"}}""")

        // The entry is removed after it has been used, so repeated access cannot grow the registry.
        assertThat(HttpClientProvider.recordedFailedResponseBody(response)).isNull()
    }

    fun test37preservesmultilinereasoningverbatimwithoutduplication() {
        val reasoning = "Step one.\n  indented line\n\nTab\tseparated."
        val responseMeta = ResponseMetaInfo.Empty
        val requestMeta = RequestMetaInfo.Empty
        val prompt = prompt("verbatim-reasoning") {
            user("do the task")
            message(Message.Reasoning(content = reasoning, metaInfo = responseMeta))
            message(
                Message.Tool.Call(
                    id = "call_1",
                    tool = "Read",
                    content = """{"path":"a.txt"}""",
                    metaInfo = responseMeta
                )
            )
            message(Message.Tool.Result(id = "call_1", tool = "Read", content = "body", metaInfo = requestMeta))
        }
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "Read",
                    description = "Reads a file",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistant = messagesOf(
            CodeGPTDeepSeekLLMClient.buildPromptRequestBody(prompt, modelId = "deepseek-v4-pro", tools = tools)
        ).single { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistant.getValue("reasoning_content").jsonPrimitive.content)
            .describedAs("reasoning must be sent back verbatim, whitespace and newlines included")
            .isEqualTo(reasoning)
        // The pure-reasoning turn duplicates reasoning into `content`; after merging with the tool
        // call the content field must not leak the reasoning text.
        assertThat(assistant.getValue("content").jsonPrimitive.content).isEmpty()
    }

    fun test38multisteptoolloopwithoutreasoningonfinalanswerdoesnotgainreasoningcontent() {
        val toolCall1 = OpenAIMessage.Assistant(
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = """{"path":"a.txt"}"""))
            )
        )
        val toolCall2 = OpenAIMessage.Assistant(
            reasoningContent = "Second thought",
            content = null,
            toolCalls = listOf(
                OpenAIToolCall(id = "call_2", function = OpenAIFunction(name = "search", arguments = """{"q":"x"}"""))
            )
        )
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("do the task")),
            OpenAIMessage.Assistant(content = Content.Text("First thought"), reasoningContent = "First thought"),
            toolCall1,
            OpenAIMessage.Tool(content = Content.Text("file body"), toolCallId = "call_1"),
            toolCall2,
            OpenAIMessage.Tool(content = Content.Text("search body"), toolCallId = "call_2"),
            OpenAIMessage.Assistant(content = Content.Text("Final answer without reasoning"))
        )
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "read_file",
                    description = "Reads a file",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistants = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = messages,
                tools = tools,
                modelId = "deepseek-v4-pro"
            )
        ).filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(3)
        assertThat(assistants[0].getValue("reasoning_content").jsonPrimitive.content).isEqualTo("First thought")
        assertThat(assistants[1].getValue("reasoning_content").jsonPrimitive.content).isEqualTo("Second thought")
        assertThat(assistants[2].containsKey("reasoning_content"))
            .`as`("final text assistant turn without reasoning must not gain an empty reasoning_content")
            .isFalse()
        assertThat(assistants[2].getValue("content").jsonPrimitive.content).isEqualTo("Final answer without reasoning")
    }

    fun test39reserializationkeepsverbatimreasoningwithoutduplication() {
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("read")),
            OpenAIMessage.Assistant(
                content = Content.Text(""),
                reasoningContent = "Exact thought with\n  newline and spaces.",
                toolCalls = listOf(
                    OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
                )
            ),
            OpenAIMessage.Tool(content = Content.Text("contents"), toolCallId = "call_1")
        )

        val preparedOnce = prepareDeepSeekMessages(messages, isReasoner = true, hasTools = true)
        val preparedTwice = prepareDeepSeekMessages(preparedOnce, isReasoner = true, hasTools = true)

        val firstAssistant = preparedOnce.filterIsInstance<OpenAIMessage.Assistant>().single()
        val secondAssistant = preparedTwice.filterIsInstance<OpenAIMessage.Assistant>().single()

        assertThat(secondAssistant.reasoningContent)
            .describedAs("Repeated normalization must preserve exact reasoning without duplication")
            .isEqualTo(firstAssistant.reasoningContent)
            .isEqualTo("Exact thought with\n  newline and spaces.")
    }

    fun test40recordedFailedResponseBodyclearsRegistryAndCallAttributesOnRepeatedRead() {
        val response = createErrorResponse(HttpStatusCode.BadRequest)
        HttpClientProvider.recordFailedResponseBody(response, """{"error":{"code":"invalid_request"}}""")

        val firstRead = HttpClientProvider.recordedFailedResponseBody(response)
        assertThat(firstRead).isEqualTo("""{"error":{"code":"invalid_request"}}""")

        val secondRead = HttpClientProvider.recordedFailedResponseBody(response)
        assertThat(secondRead).isNull()

        // Also verify the case where the response was only captured into call attributes
        val attributeOnlyResponse = createErrorResponse(HttpStatusCode.BadRequest)
        attributeOnlyResponse.call.attributes.put(
            io.ktor.util.AttributeKey("AmraiFailedResponseBody"),
            """{"error":{"code":"from_attributes"}}"""
        )
        val attributeFirstRead = HttpClientProvider.recordedFailedResponseBody(attributeOnlyResponse)
        assertThat(attributeFirstRead).isEqualTo("""{"error":{"code":"from_attributes"}}""")

        val attributeSecondRead = HttpClientProvider.recordedFailedResponseBody(attributeOnlyResponse)
        assertThat(attributeSecondRead).isNull()
    }

    fun test41dropsReasoningContentOfCompletedTurnsButKeepsTheCurrentToolLoop() {
        val completedToolCall = OpenAIMessage.Assistant(
            content = null,
            reasoningContent = "Old thought",
            toolCalls = listOf(
                OpenAIToolCall(id = "call_1", function = OpenAIFunction(name = "read_file", arguments = "{}"))
            )
        )
        val currentToolCall = OpenAIMessage.Assistant(
            content = null,
            reasoningContent = "New thought",
            toolCalls = listOf(
                OpenAIToolCall(id = "call_2", function = OpenAIFunction(name = "read_file", arguments = "{}"))
            )
        )
        val messages = listOf(
            OpenAIMessage.User(content = Content.Text("first task")),
            completedToolCall,
            OpenAIMessage.Tool(content = Content.Text("body"), toolCallId = "call_1"),
            OpenAIMessage.Assistant(content = Content.Text("First answer"), reasoningContent = "Old conclusion"),
            OpenAIMessage.User(content = Content.Text("second task")),
            currentToolCall,
            OpenAIMessage.Tool(content = Content.Text("body"), toolCallId = "call_2")
        )
        val tools = listOf(
            OpenAITool(
                OpenAIToolFunction(
                    name = "read_file",
                    description = "Reads a file",
                    parameters = buildJsonObject { put("type", JsonPrimitive("object")) }
                )
            )
        )

        val assistants = messagesOf(
            CodeGPTDeepSeekLLMClient.buildChatRequestBody(
                messages = messages,
                tools = tools,
                modelId = "deepseek-v4-pro"
            )
        ).filter { it.getValue("role").jsonPrimitive.content == "assistant" }

        assertThat(assistants).hasSize(3)
        assertThat(assistants[0].containsKey("reasoning_content"))
            .describedAs("completed tool-call turn must not resend reasoning_content")
            .isFalse()
        assertThat(assistants[0].getValue("tool_calls").jsonArray[0].jsonObject.getValue("id").jsonPrimitive.content)
            .isEqualTo("call_1")
        assertThat(assistants[1].containsKey("reasoning_content"))
            .describedAs("completed text turn must not resend reasoning_content")
            .isFalse()
        assertThat(assistants[2].getValue("reasoning_content").jsonPrimitive.content)
            .describedAs("reasoning of the active tool loop must be preserved")
            .isEqualTo("New thought")
    }
}
