package com.amrai.nextedit

import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.amrai.codecompletions.edit.GrpcClientService
import com.amrai.nextedit.NextEditProvider
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.codegpt.CodeGPTServiceSettings

class ProxyAINextEditProvider : NextEditProvider {
    override fun request(editor: Editor, fileContent: String, caretOffset: Int, addToQueue: Boolean) {
        if (service<ModelSettings>().getServiceForFeature(FeatureType.NEXT_EDIT) != ServiceType.PROXYAI
            || !service<CodeGPTServiceSettings>().state.nextEditsEnabled
        ) {
            return
        }
        editor.project?.service<GrpcClientService>()?.cancelNextEdit()
        editor.project?.service<GrpcClientService>()?.getNextEdit(
            editor,
            fileContent,
            caretOffset,
            addToQueue
        )
    }
}