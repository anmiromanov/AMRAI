package com.amrai.settings.models

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.service
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType

class ModelSettingsState : BaseState() {
    var modelSelections by map<String, ModelDetailsState>()

    /**
     * Optional cheap model id on the agent's provider. Used to summarize history and as the
     * Explorer subagent default when it is set.
     */
    var historyCompressionModel by string()

    init {
        if (modelSelections.isEmpty()) {
            initializeDefaults()
        }
    }

    private fun initializeDefaults() {
        val registry = service<ModelCatalog>()
        FeatureType.entries.forEach { featureType ->
            val defaultModel = registry.getDefaultModelForFeature(featureType)
            setModelSelection(featureType, defaultModel.model, defaultModel.provider)
        }
    }

    fun getModelSelection(featureType: FeatureType): ModelDetailsState? {
        return modelSelections[featureType.name]
    }

    fun setModelSelection(featureType: FeatureType, model: String?, provider: ServiceType) {
        modelSelections[featureType.name] = ModelDetailsState().apply {
            this.model = model
            this.provider = provider
        }
    }
}

class ModelDetailsState : BaseState() {
    var model by string()
    var provider by enum<ServiceType>()
}