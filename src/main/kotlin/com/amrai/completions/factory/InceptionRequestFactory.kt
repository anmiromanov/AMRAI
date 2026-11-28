package com.amrai.completions.factory

import com.amrai.completions.*
import com.amrai.completions.inception.InceptionChatMessage
import com.amrai.completions.inception.InceptionNextEditRequest
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.util.EditWindowFormatter.FormatResult

class InceptionRequestFactory : BaseRequestFactory() {

    override fun createNextEditRequest(params: NextEditParameters, formatResult: FormatResult): InceptionNextEditRequest {
        val model = ModelSettings.getInstance().getModelForFeature(FeatureType.NEXT_EDIT)
        val content = composeNextEditMessage(params, formatResult)
        val message = InceptionChatMessage("user", content)
        return InceptionNextEditRequest.Builder()
            .setModel(model)
            .setMessages(listOf(message))
            .build()
    }
}
