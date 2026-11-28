package com.amrai.agent.clients

import com.intellij.openapi.components.service
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.custom.CustomServicesSettings

internal fun shouldStreamCustomOpenAI(featureType: FeatureType): Boolean {
    return runCatching {
        service<CustomServicesSettings>()
            .customServiceStateForFeatureType(featureType)
            .chatCompletionSettings
            .shouldStream()
    }.getOrDefault(false)
}
