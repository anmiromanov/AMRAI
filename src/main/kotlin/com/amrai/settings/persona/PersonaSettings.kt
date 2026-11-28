package com.amrai.settings.persona

import com.intellij.openapi.components.*
import com.amrai.settings.prompts.PersonasState

@Deprecated("Use PromptsSettings instead")
@Service
@State(
    name = "AMRAI_PersonaSettings",
    storages = [Storage("AMRAI_PersonaSettings.xml")]
)
class PersonaSettings :
    SimplePersistentStateComponent<PersonaSettingsState>(PersonaSettingsState())

class PersonaSettingsState : BaseState() {
    var userCreatedPersonas by list<PersonaDetailsState>()
}

class PersonaDetailsState : BaseState() {
    var id by property(PersonasState.DEFAULT_PERSONA.id)
    var name by string(PersonasState.DEFAULT_PERSONA.name)
    var instructions by string(PersonasState.DEFAULT_PERSONA.instructions)
}
