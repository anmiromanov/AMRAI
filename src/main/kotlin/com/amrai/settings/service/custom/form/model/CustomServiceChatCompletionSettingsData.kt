package com.amrai.settings.service.custom.form.model

data class CustomServiceChatCompletionSettingsData(
    val url: String?,
    val headers: Map<String, String>,
    val body: Map<String, Any>,
    val enablePromptCacheControl: Boolean = false
)
