package com.amrai.inlineedit.engine

import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType

object InlineEditApplyStrategyFactory {
    fun get(): ApplyStrategy {
        val serviceType = ModelSettings.getInstance().getServiceForFeature(FeatureType.INLINE_EDIT)
        return if (serviceType == ServiceType.PROXYAI) ProxyAIApplyStrategy() else SearchReplaceApplyStrategy()
    }
}

