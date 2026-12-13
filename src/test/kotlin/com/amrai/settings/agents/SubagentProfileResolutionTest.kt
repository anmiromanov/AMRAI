package com.amrai.settings.agents

import com.intellij.openapi.components.service
import com.amrai.settings.ProxyAISubagent
import com.amrai.settings.ProxyAISubagentTarget
import com.amrai.settings.models.LLMClientFactory
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.CustomServiceSettingsState
import com.amrai.settings.service.custom.CustomServicesSettings
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class SubagentProfileResolutionTest : IntegrationTest() {

    fun `test pinned custom openai subagent resolves its own profile`() {
        val customServices = service<CustomServicesSettings>()
        val globalProfile = customService("Global", "global-model")
        val pinnedProfile = customService("Pinned", "pinned-model")
        customServices.state.services.clear()
        customServices.state.services.add(globalProfile)
        customServices.state.services.add(pinnedProfile)

        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(
            FeatureType.AGENT,
            globalProfile.id,
            ServiceType.CUSTOM_OPENAI
        )
        val parentSelection = modelSettings.getModelSelectionForFeature(FeatureType.AGENT)
        assertThat(parentSelection.serviceId).isEqualTo(globalProfile.id)

        val subagent = ProxyAISubagent(
            id = 3,
            title = "Pinned Custom",
            objective = "Use the pinned custom OpenAI profile",
            tools = emptyList(),
            target = ProxyAISubagentTarget(
                native = ProxyAISubagentTarget.Native(
                    provider = ServiceType.CUSTOM_OPENAI,
                    model = pinnedProfile.id
                )
            )
        )

        val resolved = SubagentRuntimeResolver.resolve(
            configuredSubagent = subagent,
            parentSelection = parentSelection,
            modelSettings = modelSettings
        ) as ResolvedSubagentRuntime.Native

        assertThat(resolved.provider).isEqualTo(ServiceType.CUSTOM_OPENAI)
        assertThat(resolved.selection.serviceId).isEqualTo(pinnedProfile.id)
        assertThat(resolved.selection.modelId).isEqualTo("pinned-model")

        val resolvedState = LLMClientFactory.resolveCustomServiceState(
            featureType = FeatureType.AGENT,
            customServiceId = resolved.selection.serviceId
        )
        assertThat(resolvedState.id).isEqualTo(pinnedProfile.id)
        assertThat(resolvedState.name).isEqualTo("Pinned")
    }

    fun `test custom openai client falls back to feature profile without explicit id`() {
        val customServices = service<CustomServicesSettings>()
        val globalProfile = customService("Global", "global-model")
        val otherProfile = customService("Other", "other-model")
        customServices.state.services.clear()
        customServices.state.services.add(globalProfile)
        customServices.state.services.add(otherProfile)

        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(
            FeatureType.AGENT,
            globalProfile.id,
            ServiceType.CUSTOM_OPENAI
        )

        val resolvedState = LLMClientFactory.resolveCustomServiceState(
            featureType = FeatureType.AGENT,
            customServiceId = null
        )
        assertThat(resolvedState.id).isEqualTo(globalProfile.id)
    }

    fun `test explorer on deepseek reasoner defaults to deepseek chat`() {
        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(FeatureType.AGENT, "deepseek-v4-pro", ServiceType.DEEPSEEK)
        val parentSelection = modelSettings.getModelSelectionForFeature(FeatureType.AGENT)
        assertThat(parentSelection.modelId).isEqualTo("deepseek-v4-pro")

        val resolved = SubagentRuntimeResolver.resolve(
            configuredSubagent = explorer(),
            parentSelection = parentSelection,
            modelSettings = modelSettings
        ) as ResolvedSubagentRuntime.Native

        assertThat(resolved.provider).isEqualTo(ServiceType.DEEPSEEK)
        assertThat(resolved.selection.modelId).isEqualTo("deepseek-chat")
    }

    fun `test explorer uses configured cheap model on custom openai`() {
        val customServices = service<CustomServicesSettings>()
        val expensive = customService("Expensive", "expensive-model")
        val cheap = customService("Cheap", "cheap-model")
        customServices.state.services.clear()
        customServices.state.services.add(expensive)
        customServices.state.services.add(cheap)

        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(FeatureType.AGENT, expensive.id, ServiceType.CUSTOM_OPENAI)
        modelSettings.setHistoryCompressionModel(cheap.id)
        val parentSelection = modelSettings.getModelSelectionForFeature(FeatureType.AGENT)

        val resolved = SubagentRuntimeResolver.resolve(
            configuredSubagent = explorer(),
            parentSelection = parentSelection,
            modelSettings = modelSettings
        ) as ResolvedSubagentRuntime.Native

        assertThat(resolved.selection.serviceId).isEqualTo(cheap.id)
        assertThat(resolved.selection.modelId).isEqualTo("cheap-model")
    }

    fun `test explorer without cheap model inherits the parent`() {
        val customServices = service<CustomServicesSettings>()
        val expensive = customService("Expensive", "expensive-model")
        customServices.state.services.clear()
        customServices.state.services.add(expensive)

        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(FeatureType.AGENT, expensive.id, ServiceType.CUSTOM_OPENAI)
        modelSettings.setHistoryCompressionModel(null)
        val parentSelection = modelSettings.getModelSelectionForFeature(FeatureType.AGENT)

        val resolved = SubagentRuntimeResolver.resolve(
            configuredSubagent = explorer(),
            parentSelection = parentSelection,
            modelSettings = modelSettings
        ) as ResolvedSubagentRuntime.Native

        assertThat(resolved.selection.serviceId).isEqualTo(expensive.id)
    }

    fun `test pinned explorer model wins over the cheap default`() {
        val modelSettings = service<ModelSettings>()
        modelSettings.setModelWithProvider(FeatureType.AGENT, "deepseek-v4-pro", ServiceType.DEEPSEEK)
        val parentSelection = modelSettings.getModelSelectionForFeature(FeatureType.AGENT)

        val pinnedExplorer = ProxyAISubagent(
            id = SubagentDefaults.EXPLORER_ID,
            title = "Explorer",
            objective = "explore",
            tools = emptyList(),
            target = ProxyAISubagentTarget(
                native = ProxyAISubagentTarget.Native(
                    provider = ServiceType.DEEPSEEK,
                    model = "deepseek-flash"
                )
            )
        )

        val resolved = SubagentRuntimeResolver.resolve(
            configuredSubagent = pinnedExplorer,
            parentSelection = parentSelection,
            modelSettings = modelSettings
        ) as ResolvedSubagentRuntime.Native

        assertThat(resolved.selection.modelId).isEqualTo("deepseek-flash")
    }

    private fun explorer() = ProxyAISubagent(
        id = SubagentDefaults.EXPLORER_ID,
        title = "Explorer",
        objective = "Read-only subagent for codebase exploration.",
        tools = emptyList()
    )

    private fun customService(name: String, model: String): CustomServiceSettingsState {
        return CustomServiceSettingsState().apply {
            this.name = name
            chatCompletionSettings.url = "https://example.com/v1/chat/completions"
            chatCompletionSettings.body.clear()
            chatCompletionSettings.body["model"] = model
        }
    }
}
