package com.amrai.settings.service.custom.form.model

import com.amrai.settings.service.custom.DEFAULT_CUSTOM_OPENAI_CONTEXT_WINDOW_SIZE
import com.amrai.settings.service.custom.template.CustomServiceTemplate
import java.util.UUID

data class CustomServiceSettingsData(
    val id: String = UUID.randomUUID().toString(),
    val name: String?,
    val template: CustomServiceTemplate,
    val apiKey: String?,
    val contextWindowSize: Long = DEFAULT_CUSTOM_OPENAI_CONTEXT_WINDOW_SIZE,
    val chatCompletionSettings: CustomServiceChatCompletionSettingsData,
    val codeCompletionSettings: CustomServiceCodeCompletionSettingsData
)
