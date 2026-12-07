package com.amrai.agent.clients

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.credentials.CredentialsStore.setCredential
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import testsupport.IntegrationTest
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange

class TempSseInterceptorDebugTest : IntegrationTest() {

    fun testDebugSse400Body() {
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        expectDeepSeek(
            BasicHttpExchange {
                ResponseEntity("""{"error":{"message":"Missing reasoning_content in assistant message"}}""", 400)
            }
        )
        val client = CodeGPTDeepSeekLLMClient(
            apiKey = "TEST_API_KEY",
            baseUrl = System.getProperty("deepseek.baseUrl"),
        )
        val model = LLModel(
            provider = LLMProvider.DeepSeek,
            id = "deepseek-flash",
            capabilities = listOf(LLMCapability.Completion),
        )
        val prompt = prompt("dbg") { user("hello") }
        val exception = runCatching {
            runBlocking { client.executeStreaming(prompt, model, emptyList()).toList() }
        }.exceptionOrNull()
        var cause: Throwable? = exception
        while (cause != null) {
            println("DEBUG_CAUSE: ${cause.javaClass.name}: ${cause.message}")
            cause = cause.cause
        }
        println("DEBUG_EXCEPTION_MESSAGE: ${exception?.message}")
        runBlocking { (client as ai.koog.prompt.executor.clients.LLMClient).close() }
    }
}
