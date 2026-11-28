package com.amrai.ui.textarea.lookup.action.personas

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.settings.prompts.PersonaDetails
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.PersonaTagDetails
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem

class PersonaActionItem(
    private val personaDetails: PersonaDetails
) : AbstractLookupActionItem() {

    override val displayName = personaDetails.name
    override val icon = AllIcons.General.User

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(PersonaTagDetails(personaDetails))
    }
}
