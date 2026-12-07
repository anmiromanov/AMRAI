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

    private fun customService(name: String, model: String): CustomServiceSettingsState {
        return CustomServiceSettingsState().apply {
            this.name = name
            chatCompletionSettings.url = "https://example.com/v1/chat/completions"
            chatCompletionSettings.body.clear()
            chatCompletionSettings.body["model"] = model
        }
    }
}
