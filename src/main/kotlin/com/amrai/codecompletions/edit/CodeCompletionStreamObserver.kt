package com.amrai.codecompletions.edit

import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Editor
import com.amrai.CodeGPTKeys
import com.amrai.completions.CompletionError
import com.amrai.completions.CompletionStreamEventListener
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.ui.OverlayUtil
import com.amrai.service.PartialCodeCompletionResponse
import io.grpc.Status
import io.grpc.StatusRuntimeException
import io.grpc.stub.StreamObserver

class CodeCompletionStreamObserver(
    private val editor: Editor,
    private val eventListener: CompletionStreamEventListener,
) : StreamObserver<PartialCodeCompletionResponse> {

    companion object {
        private val logger = thisLogger()
    }

    private val messageBuilder = StringBuilder()
    override fun onNext(value: PartialCodeCompletionResponse) {
        if (ConfigurationSettings.getState().debugModeEnabled) {
            logger.info("Autocomplete gRPC response chunk: $value")
        }
        CodeGPTKeys.LAST_COMPLETION_RESPONSE_ID.set(editor, value.id)
        messageBuilder.append(value.partialCompletion)
        eventListener.onMessage(value.partialCompletion)
    }

    override fun onError(t: Throwable?) {
        if (t is StatusRuntimeException) {
            val code = t.status.code
            if (code == Status.Code.CANCELLED || code == Status.Code.DEADLINE_EXCEEDED) {
                eventListener.onComplete(messageBuilder)
                return
            }

            if (code == Status.Code.UNAVAILABLE) {
                eventListener.onError(CompletionError("Connection unavailable"), t)
                return
            }
        }

        logger.error("Unexpected error occurred while fetching code completion", t)
        OverlayUtil.showNotification(
            t?.message ?: "Something went wrong",
            NotificationType.ERROR
        )
        eventListener.onError(
            CompletionError(t?.message ?: "Code completion error"),
            t ?: Throwable()
        )
    }

    override fun onCompleted() {
        if (ConfigurationSettings.getState().debugModeEnabled) {
            logger.info("Autocomplete gRPC stream completed")
        }
        eventListener.onComplete(messageBuilder)
    }
}
