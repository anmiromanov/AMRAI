package com.amrai.inlineedit

import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.amrai.codecompletions.CompletionProgressNotifier
import com.amrai.completions.ChatCompletionParameters
import com.amrai.completions.ChatError
import com.amrai.completions.CompletionResponseEventListener
import com.amrai.ui.OverlayUtil

class InlineAskResponseListener(
    private val project: Project,
    private val inlay: InlineEditInlay,
) : CompletionResponseEventListener {

    private val logger = Logger.getInstance(InlineAskResponseListener::class.java)
    private val builder = StringBuilder()

    override fun handleRequestOpen() {
        runInEdt { inlay.setThinkingVisible(true) }
        CompletionProgressNotifier.update(project, true)
    }

    override fun handleMessage(message: String) {
        builder.append(message)
        inlay.updateAskResponseStream(message)
        inlay.setAskLastAssistantResponse(builder.toString())
    }

    override fun handleCompleted(fullMessage: String, callParameters: ChatCompletionParameters) {
        try {
            runInEdt {
                inlay.onCompletionFinished()
                inlay.setAskLastAssistantResponse(fullMessage)
                inlay.updateApplyVisibilityAfterComplete(fullMessage)
                CompletionProgressNotifier.update(project, false)
            }
        } catch (e: Exception) {
            logger.warn("Inline Ask completion finalize failed", e)
        }
    }

    override fun handleError(error: ChatError, ex: Throwable) {
        runInEdt {
            inlay.onCompletionFinished()
            CompletionProgressNotifier.update(project, false)
            val message = error.message.ifBlank { ex.message ?: "Something went wrong" }
            OverlayUtil.showNotification(message)
        }
    }
}
