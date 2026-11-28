package com.amrai.settings.service.codegpt

import com.intellij.openapi.components.*
import com.amrai.settings.models.ModelCatalog

@Service
@State(
    name = "AMRAI_CodeGPTServiceSettings_280",
    storages = [Storage("AMRAI_CodeGPTServiceSettings_280.xml")]
)
class CodeGPTServiceSettings :
    SimplePersistentStateComponent<CodeGPTServiceSettingsState>(CodeGPTServiceSettingsState())

class CodeGPTServiceSettingsState : BaseState() {
    var chatCompletionSettings by property(CodeGPTServiceChatCompletionSettingsState())
    var codeCompletionSettings by property(CodeGPTServiceCodeCompletionSettingsState())
    var nextEditsEnabled by property(true)
}

class CodeGPTServiceChatCompletionSettingsState : BaseState() {
    var model by string(ModelCatalog.GPT_5_MINI)
}

class CodeGPTServiceCodeCompletionSettingsState : BaseState() {
    var codeCompletionsEnabled by property(true)
    var model by string(ModelCatalog.MERCURY_EDIT2)
}
