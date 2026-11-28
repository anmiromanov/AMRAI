package com.amrai.completions

import com.intellij.openapi.diagnostic.Logger
import com.amrai.util.ReasoningFrameTextAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal object ChatStreamingCompletionRunner : CompletionRunner {

    private val LOG = Logger.getInstance(ChatStreamingCompletionRunner::class.java)

    override fun run(request: CompletionRunnerRequest): CancellableRequest {
        val chatRequest = request as? CompletionRunnerRequest.Chat
            ?: throw IllegalArgumentException("ChatStreamingCompletionRunner can only run Chat requests")
        return executeAsync(chatRequest)
    }

    private fun executeAsync(request: CompletionRunnerRequest.Chat): CancellableRequest {
        val asyncRequest = AsyncRequestContext()
        val scope = asyncRequest.scope

        request.eventListener.onOpen()
        val job = scope.launch {
            val messageBuilder = StringBuilder()
            try {
                streamOrFallback(request, messageBuilder)

                if (asyncRequest.isCancelled()) {
                    request.eventListener.onCancelled(StringBuilder(messageBuilder))
                    return@launch
                }
                request.eventListener.onComplete(StringBuilder(messageBuilder))
            } catch (_: CancellationException) {
                request.eventListener.onCancelled(StringBuilder(messageBuilder))
            } catch (exception: Throwable) {
                request.eventListener.onError(
                    ChatError(exception.message ?: "Failed to complete request"),
                    exception
                )
            } finally {
                runCatching { request.executor.close() }
                scope.cancel()
            }
        }
        asyncRequest.attach(job)

        return asyncRequest.cancellableRequest
    }

    private suspend fun streamOrFallback(
        request: CompletionRunnerRequest.Chat,
        messageBuilder: StringBuilder
    ) {
        val frameAdapter = ReasoningFrameTextAdapter()

        try {
            request.executor.executeStreaming(request.prompt, request.model, emptyList())
                .collect { frame ->
                    frameAdapter.consume(frame).forEach { chunk ->
                        emit(chunk, request, messageBuilder)
                    }
                }
        } catch (exception: CancellationException) {
            // Never mask cancellation with a fallback request.
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Streaming chat completion failed", exception)
        }

        // If the stream ended without producing any content (e.g. an empty SSE stream),
        // fall back to a non-streaming request so the response still renders.
        if (messageBuilder.isEmpty()) {
            val responses = request.executor.execute(request.prompt, request.model, emptyList())
            val text = CompletionTextExtractor.extract(responses)
            emit(text, request, messageBuilder)
        }
    }

    private fun emit(
        text: String,
        request: CompletionRunnerRequest.Chat,
        messageBuilder: StringBuilder
    ) {
        if (text.isNotEmpty()) {
            messageBuilder.append(text)
            request.eventListener.onMessage(text)
        }
    }
}
