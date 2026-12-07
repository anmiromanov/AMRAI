package com.amrai.settings.service.deepseek

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service
@State(name = "AMRAI_DeepSeekSettings", storages = [Storage("AMRAI_DeepSeekSettings.xml")])
class DeepSeekSettings :
    SimplePersistentStateComponent<DeepSeekSettingsState>(DeepSeekSettingsState())

class DeepSeekSettingsState : BaseState() {
    var codeCompletionsEnabled by property(false)
    var availableModels by list<String>()
}
