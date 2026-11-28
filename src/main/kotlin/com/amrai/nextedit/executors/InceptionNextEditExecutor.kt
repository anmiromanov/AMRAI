package com.amrai.nextedit.executors

import com.amrai.agent.clients.HttpClientProvider
import com.amrai.agent.clients.InceptionAILLMClient
import com.amrai.completions.inception.InceptionChatCompletionResponse
import com.amrai.completions.inception.InceptionNextEditRequest
import com.amrai.credentials.CredentialsStore.CredentialKey
import com.amrai.credentials.CredentialsStore.getCredential

internal object InceptionNextEditExecutor {
    fun execute(request: InceptionNextEditRequest): InceptionChatCompletionResponse {
        val apiKey = getCredential(CredentialKey.InceptionApiKey) ?: ""
        return InceptionAILLMClient(
            apiKey = apiKey,
            baseClient = HttpClientProvider.createHttpClient()
        ).use { client ->
            client.getNextEditCompletion(request)
        }
    }
}
