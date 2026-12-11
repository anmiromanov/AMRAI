package com.amrai.agent.clients

import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.models.OpenAIChatCompletionResponse
import ai.koog.prompt.message.LLMChoice
import com.amrai.agent.cache.PromptCacheUsage
import com.amrai.agent.cache.withCacheUsage
import com.amrai.codecompletions.InfillRequest
import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders

class CodeGPTOpenAILLMClient(
    private val apiKey: String,
    private val organization: String?,
    private val baseUrl: String,
    private val model: String,
    private val baseClient: HttpClient = HttpClientProvider.createHttpClient()
) : OpenAILLMClient(
    apiKey = apiKey,
    settings = OpenAIClientSettings(baseUrl = baseUrl),
    baseClient = baseClient
),
    CodeCompletionCapable {

    override fun processProviderChatResponse(response: OpenAIChatCompletionResponse): List<LLMChoice> {
        val choices = super.processProviderChatResponse(response)
        val cachedTokens = response.usage?.promptTokensDetails?.cachedTokens ?: return choices
        val usage = PromptCacheUsage(cachedInputTokens = cachedTokens.toLong())
        return choices.map { choice ->
            choice.map { message -> message.copy(updatedMetaInfo = message.metaInfo.withCacheUsage(usage)) }
        }
    }

    override suspend fun getCodeCompletion(infillRequest: InfillRequest): String {
        val headers = buildMap {
            if (apiKey.isNotBlank()) {
                put(HttpHeaders.Authorization, "Bearer $apiKey")
            }
            put("X-LLM-Application-Tag", "codegpt")
            organization?.takeIf { it.isNotBlank() }?.let {
                put("OpenAI-Organization", it)
            }
        }

        return parseOpenAITextCompletion(
            postCompletionJson(
                client = baseClient,
                url = "$baseUrl/v1/completions",
                headers = headers,
                body = buildOpenAIStyleCompletionBody(model, infillRequest)
            )
        )
    }
}
