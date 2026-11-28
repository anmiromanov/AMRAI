package com.amrai.nextedit

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.amrai.codecompletions.CompletionProgressNotifier
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType

object NextEditCoordinator {

    private val providers: Map<ServiceType, NextEditProvider> = mapOf(
        ServiceType.PROXYAI to ProxyAINextEditProvider(),
        ServiceType.INCEPTION to InceptionNextEditProvider()
    )

    fun requestNextEdit(
        editor: Editor,
        fileContent: String,
        caretOffset: Int = runReadAction { editor.caretModel.offset },
        addToQueue: Boolean = false,
    ) {
        val serviceType =
            service<ModelSettings>().getServiceForFeature(FeatureType.NEXT_EDIT)
        val provider = providers[serviceType] ?: return

        editor.project?.let { CompletionProgressNotifier.Companion.update(it, true) }
        provider.request(editor, fileContent, caretOffset, addToQueue)
    }
}