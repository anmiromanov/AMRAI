package com.amrai.codecompletions

import com.intellij.openapi.components.service
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import testsupport.http.ResponseEntity
import testsupport.http.exchange.BasicHttpExchange
import testsupport.json.JSONUtil.e
import testsupport.json.JSONUtil.jsonArray
import testsupport.json.JSONUtil.jsonMap
import testsupport.json.JSONUtil.jsonMapResponse
import com.amrai.completions.CompletionError
import com.amrai.completions.CompletionStreamEventListener
import com.amrai.credentials.CredentialsStore.CredentialKey.DeepSeekApiKey
import com.amrai.credentials.CredentialsStore.setCredential
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.deepseek.DeepSeekSettings
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DeepSeekCodeCompletionIntegrationTest : IntegrationTest() {

    private lateinit var listener: RecordingCompletionListener

    override fun setUp() {
        super.setUp()
        setCredential(DeepSeekApiKey, "TEST_API_KEY")
        service<ModelSettings>().setModel(FeatureType.CODE_COMPLETION, "deepseek-flash", ServiceType.DEEPSEEK)
        service<DeepSeekSettings>().state.codeCompletionsEnabled = true
        listener = RecordingCompletionListener()
    }

    fun testFimCompletionIsSentToBetaCompletionsAndDeliveredToListener() {
        expectDeepSeek(BasicHttpExchange { request ->
            assertThat(request.uri.path).isEqualTo("/beta/completions")
            assertThat(request.method).isEqualTo("POST")
            assertThat(request.body["model"]).isEqualTo("deepseek-flash")
            assertThat(request.body["prompt"]).isEqualTo("def fib(a):")
            assertThat(request.body["suffix"]).isEqualTo("    return a")
            assertThat(request.body["stream"]).isEqualTo(false)
            ResponseEntity(
                jsonMapResponse(
                    e("choices", jsonArray(jsonMap(e("text", "completed code"))))
                )
            )
        })

        val request = service<CodeCompletionService>().getCodeCompletionAsync(
            InfillRequest.Builder("def fib(a):", "    return a", 0).build(),
            listener
        )

        try {
            listener.awaitCompletion()
        } finally {
            request.cancel()
        }

        assertThat(listener.error).isNull()
        assertThat(listener.messages).containsExactly("completed code")
        assertThat(listener.completedText).isEqualTo("completed code")
    }

    fun testApiErrorIsSurfacedThroughListenerOnError() {
        expectDeepSeek(BasicHttpExchange {
            ResponseEntity(
                body = jsonMapResponse(
                    e("error", jsonMap(e("message", "Authentication Fails")))
                ),
                statusCode = 401
            )
        })

        val request = service<CodeCompletionService>().getCodeCompletionAsync(
            InfillRequest.Builder("def fib(a):", "    return a", 0).build(),
            listener
        )

        try {
            listener.awaitCompletion()
        } finally {
            request.cancel()
        }

        assertThat(listener.error).isNotNull()
        assertThat(listener.error!!.message).contains("Authentication Fails")
        assertThat(listener.messages).isEmpty()
    }

    fun testCodeCompletionsDisabledToggleReturnsFalse() {
        service<DeepSeekSettings>().state.codeCompletionsEnabled = false

        assertThat(service<CodeCompletionService>().isCodeCompletionsEnabled(ServiceType.DEEPSEEK)).isFalse()
    }

    private class RecordingCompletionListener : CompletionStreamEventListener {

        private val latch = CountDownLatch(1)

        val messages = mutableListOf<String>()
        var completedText: String? = null
        var error: CompletionError? = null

        override fun onMessage(message: String) {
            messages += message
        }

        override fun onComplete(messageBuilder: StringBuilder) {
            completedText = messageBuilder.toString()
            latch.countDown()
        }

        override fun onCancelled(messageBuilder: StringBuilder) {
            latch.countDown()
        }

        override fun onError(error: CompletionError, ex: Throwable) {
            this.error = error
            latch.countDown()
        }

        fun awaitCompletion() {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue()
        }
    }
}
