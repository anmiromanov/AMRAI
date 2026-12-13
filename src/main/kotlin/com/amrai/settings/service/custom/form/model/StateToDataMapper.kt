package com.amrai.settings.service.custom.form.model

import com.amrai.credentials.CredentialsStore
import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceCodeCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceSettingsState
import com.amrai.settings.service.custom.CustomServicesState
import java.util.UUID

fun CustomServicesState.mapToData(): CustomServicesStateData =
    CustomServicesStateData(services.map { it.mapToData() })

fun CustomServiceSettingsState.mapToData(): CustomServiceSettingsData =
    CustomServiceSettingsData(
        id = id ?: UUID.randomUUID().toString(),
        name = name,
        template = template,
        apiKey = if (!id.isNullOrEmpty())
            CredentialsStore.getCredential(CredentialsStore.CredentialKey.CustomServiceApiKeyById(id!!))
        else null,
        contextWindowSize = contextWindowSize,
        chatCompletionSettings = chatCompletionSettings.mapToData(),
        codeCompletionSettings = codeCompletionSettings.mapToData()
    )

fun CustomServiceChatCompletionSettingsState.mapToData(): CustomServiceChatCompletionSettingsData =
    CustomServiceChatCompletionSettingsData(
        url = url ?: "",
        headers = headers,
        body = body,
        enablePromptCacheControl = enablePromptCacheControl
    )

fun CustomServiceCodeCompletionSettingsState.mapToData(): CustomServiceCodeCompletionSettingsData =
    CustomServiceCodeCompletionSettingsData(
        codeCompletionsEnabled = codeCompletionsEnabled,
        parseResponseAsChatCompletions = parseResponseAsChatCompletions,
        infillTemplate = infillTemplate,
        url = url ?: "",
        headers = headers,
        body = body
    )
