package com.amrai.settings.service.custom.form.model

import com.amrai.settings.service.custom.CustomServiceChatCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceCodeCompletionSettingsState
import com.amrai.settings.service.custom.CustomServiceSettingsState
import java.util.UUID


fun CustomServiceSettingsData.mapToState(): CustomServiceSettingsState =
    CustomServiceSettingsState().also { serviceState ->
        serviceState.id = if (id.isBlank()) UUID.randomUUID().toString() else id
        serviceState.name = name
        serviceState.template = template
        serviceState.contextWindowSize = contextWindowSize
        serviceState.chatCompletionSettings = chatCompletionSettings.mapToState()
        serviceState.codeCompletionSettings = codeCompletionSettings.mapToState()
    }

fun CustomServiceChatCompletionSettingsData.mapToState(): CustomServiceChatCompletionSettingsState =
    CustomServiceChatCompletionSettingsState().also { serviceState ->
        serviceState.url = url
        serviceState.headers = headers.toMutableMap()
        serviceState.body = body.toMutableMap()
        serviceState.enablePromptCacheControl = enablePromptCacheControl
    }

fun CustomServiceCodeCompletionSettingsData.mapToState(): CustomServiceCodeCompletionSettingsState =
    CustomServiceCodeCompletionSettingsState().also { serviceState ->
        serviceState.codeCompletionsEnabled = codeCompletionsEnabled
        serviceState.parseResponseAsChatCompletions = parseResponseAsChatCompletions
        serviceState.infillTemplate = infillTemplate
        serviceState.url = url
        serviceState.headers = headers.toMutableMap()
        serviceState.body = body.toMutableMap()
    }
