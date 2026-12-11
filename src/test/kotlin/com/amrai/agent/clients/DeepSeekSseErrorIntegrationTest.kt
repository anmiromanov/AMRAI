package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.credentials.CredentialsStore.setCredential
import io.ktor.client.HttpClient
import io.ktor.client.plugins.sse.SSEClientException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

/**
 * End-to-end check of the failed-response interceptor installed by [HttpClientProvider]: a streaming
 * request answered with HTTP 400 must surface the provider's error body instead of the generic SSE
 * "Expected status code 200" message. Lives in its own JUnit-3 class because it spins up a client.
 */
class DeepSeekSseErrorIntegrationTest : IntegrationTest() {

    fun testStreamingRequestSurfacesProviderErrorBodyFromSse400() {
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        // The failed-response interceptor is part of the client produced by HttpClientProvider;
        // installing it on a plain Ktor client mirrors that setup for the mock-backed request.
        val interceptedBaseClient = with(HttpClientProvider) { HttpClient().installFailedResponseBodySaving() }
        expectDeepSeekError(
            statusCode = 400,
            errorBody = """{"error":{"message":"Missing reasoning_content in assistant message"}}"""
        )

        val client = CodeGPTDeepSeekLLMClient(
            apiKey = "TEST_API_KEY",
            baseUrl = System.getProperty("deepseek.baseUrl"),
            baseClient = interceptedBaseClient,
        )
        val model = LLModel(
            provider = LLMProvider.DeepSeek,
            id = "deepseek-flash",
            capabilities = listOf(LLMCapability.Completion, LLMCapability.Tools),
        )
        val prompt = prompt("sse-400") { user("hello") }

        val exception = org.assertj.core.api.Assertions.catchThrowableOfType(
            LLMClientException::class.java
        ) {
            runBlocking {
                client.executeStreaming(prompt, model, emptyList()).toList()
            }
        }

        assertThat(exception).isNotNull
        assertThat(exception!!.message)
            .contains("Provider error (HTTP 400)")
            .contains("Missing reasoning_content in assistant message")

        // The captured body must be consumed by the first error read: neither the registry nor the
        // response call attributes may retain it after the message has been extracted.
        val sseException = generateSequence<Throwable>(exception!!) { it.cause }
            .filterIsInstance<SSEClientException>()
            .firstOrNull()
        assertThat(sseException).isNotNull
        assertThat(HttpClientProvider.recordedFailedResponseBody(sseException!!.response)).isNull()
    }
}
