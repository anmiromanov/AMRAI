package com.amrai.settings.service.custom

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.core.type.TypeReference
import com.intellij.openapi.components.*
import com.intellij.util.xmlb.annotations.OptionTag
import com.amrai.codecompletions.InfillPromptTemplate
import com.amrai.credentials.CredentialsStore
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.custom.template.CustomServiceChatCompletionTemplate
import com.amrai.settings.service.custom.template.CustomServiceCodeCompletionTemplate
import com.amrai.settings.service.custom.template.CustomServiceTemplate
import com.amrai.util.BaseConverter
import java.util.UUID
import com.amrai.util.MapConverter

private const val DEFAULT_SERVICE_SETTINGS_NAME = "Default"
const val DEFAULT_CUSTOM_OPENAI_CONTEXT_WINDOW_SIZE = 200_000L
const val DEFAULT_CUSTOM_OPENAI_MAX_OUTPUT_TOKENS = 32_768L

@Service
@State(
    name = "AMRAI_CustomServiceSettings",
    storages = [Storage("AMRAI_CustomServiceSettings.xml")]
)
@Deprecated("Migrate to CustomServicesSettings")
class CustomServiceSettings :
    SimplePersistentStateComponent<CustomServiceSettingsState>(CustomServiceSettingsState()) {

    override fun loadState(state: CustomServiceSettingsState) {
        if (state.url != null || state.body.isNotEmpty() || state.headers.isNotEmpty()) {
            super.loadState(this.state.apply {
                // Migrate old settings
                template = state.template
                chatCompletionSettings.url = state.url
                chatCompletionSettings.body = state.body
                chatCompletionSettings.headers = state.headers
                url = null
                body = mutableMapOf()
                headers = mutableMapOf()
            })
        } else {
            super.loadState(state)
        }
    }
}

@Service
@State(
    name = "AMRAI_CustomServicesSettings",
    storages = [Storage("AMRAI_CustomServicesSettings.xml")]
)
class CustomServicesSettings :
    SimplePersistentStateComponent<CustomServicesState>(CustomServicesState()) {

    override fun initializeComponent() {
        super.initializeComponent()
        val oldSettingsService = serviceOrNull<CustomServiceSettings>()

        // This line checks if the legacy API key exists to determine if migration of old settings is needed
        val oldApiKey =
            CredentialsStore.getCredential(CredentialsStore.CredentialKey.CustomServiceApiKeyLegacy)

        if (oldSettingsService != null && oldApiKey != null) {
            val migrated = CustomServiceSettingsState().apply { copyFrom(oldSettingsService.state) }
            state.services.clear()
            state.services.add(migrated)

            CredentialsStore.setCredential(
                CredentialsStore.CredentialKey.CustomServiceApiKeyLegacy,
                null
            )

            oldSettingsService.state.apply {
                template = CustomServiceTemplate.OPENAI
                chatCompletionSettings = chatCompletionSettings.apply {
                    url = ""
                    headers = mutableMapOf()
                    body = mutableMapOf()
                }
                codeCompletionSettings = codeCompletionSettings.apply {
                    codeCompletionsEnabled = false
                    parseResponseAsChatCompletions = false
                    infillTemplate = InfillPromptTemplate.OPENAI
                    url = ""
                    headers = mutableMapOf()
                    body = mutableMapOf()
                }
                url = null
                body = mutableMapOf()
                headers = mutableMapOf()
            }
        }

        state.services.forEach { svc ->
            if (svc.id.isNullOrBlank()) {
                svc.id = UUID.randomUUID().toString()
            }
        }

        runCatching {
            val services = state.services.filter { !it.id.isNullOrBlank() }
            val groups = services.groupBy { it.name ?: "" }
            services.forEach { svc ->
                val id = svc.id ?: return@forEach
                val name = svc.name ?: return@forEach
                val unique = name.isNotEmpty() && (groups[name]?.size == 1)
                if (unique) {
                    val idKey = CredentialsStore.CredentialKey.CustomServiceApiKeyById(id)
                    val hasId = !CredentialsStore.getCredential(idKey).isNullOrEmpty()
                    if (!hasId) {
                        val legacy = CredentialsStore.getCredential(
                            CredentialsStore.CredentialKey.CustomServiceApiKey(name)
                        )
                        if (!legacy.isNullOrEmpty()) {
                            CredentialsStore.setCredential(idKey, legacy)
                        }
                    }
                }
            }
        }
    }

    fun findServiceState(serviceId: String?): CustomServiceSettingsState? {
        val id = serviceId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return state.services.firstOrNull { it.id == id }
    }

    fun customServiceStateForFeatureType(featureType: FeatureType): CustomServiceSettingsState {
        val modelSelection = service<ModelSettings>()
        val featureSelection = modelSelection.getModelSelectionForFeature(featureType)

        if (featureSelection.provider != ServiceType.CUSTOM_OPENAI)
            throw IllegalStateException(
                "Current selected ServiceType (${featureSelection}) is not of type 'CUSTOM_OPENAI'. " +
                        "This function should not be called in this context!"
            )

        return this.state.services.find { it.id == featureSelection.serviceId }
            ?: throw IllegalStateException("Unable to find custom service with id '${featureSelection.serviceId}'.")
    }
}

private class CustomServiceSettingsListConverter : BaseConverter<List<CustomServiceSettingsState>>(
    object : TypeReference<List<CustomServiceSettingsState>>() {}
)

@JsonIgnoreProperties(ignoreUnknown = true)
class CustomServicesState(
    initialState: CustomServiceSettingsState = CustomServiceSettingsState()
) : BaseState() {
    @get:OptionTag(converter = CustomServiceSettingsListConverter::class)
    var services by list<CustomServiceSettingsState>()

    init {
        services.add(initialState)
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
class CustomServiceSettingsState : BaseState() {
    var id by string(UUID.randomUUID().toString())
    var name by string(DEFAULT_SERVICE_SETTINGS_NAME)
    var template by enum(CustomServiceTemplate.OPENAI)
    var contextWindowSize by property(DEFAULT_CUSTOM_OPENAI_CONTEXT_WINDOW_SIZE)
    var chatCompletionSettings by property(CustomServiceChatCompletionSettingsState())
    var codeCompletionSettings by property(CustomServiceCodeCompletionSettingsState())

    @Deprecated("", ReplaceWith("this.chatCompletionSettings.url"))
    var url by string()

    @Deprecated("", ReplaceWith("this.chatCompletionSettings.headers"))
    var headers by map<String, String>()

    @get:OptionTag(converter = MapConverter::class)
    @Deprecated("", ReplaceWith("this.chatCompletionSettings.body"))
    var body by map<String, Any>()
}

@JsonIgnoreProperties(ignoreUnknown = true)
class CustomServiceChatCompletionSettingsState : BaseState() {
    var url by string(CustomServiceChatCompletionTemplate.OPENAI.url)
    var headers by map<String, String>()
    var enablePromptCacheControl by property(false)

    @get:OptionTag(converter = MapConverter::class)
    var body by map<String, Any>()

    init {
        headers.putAll(CustomServiceChatCompletionTemplate.OPENAI.headers)
        body.putAll(CustomServiceChatCompletionTemplate.OPENAI.body)
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
class CustomServiceCodeCompletionSettingsState : BaseState() {
    var codeCompletionsEnabled by property(true)
    var parseResponseAsChatCompletions by property(false)
    var infillTemplate by enum(InfillPromptTemplate.OPENAI)
    var url by string(CustomServiceCodeCompletionTemplate.OPENAI.url)
    var headers by map<String, String>()

    @get:OptionTag(converter = MapConverter::class)
    var body by map<String, Any>()

    init {
        headers.putAll(CustomServiceCodeCompletionTemplate.OPENAI.headers)
        body.putAll(CustomServiceCodeCompletionTemplate.OPENAI.body)
    }
}
