package com.amrai.ui.textarea.lookup.group

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.amrai.settings.skills.SkillDescriptor
import com.amrai.ui.textarea.UserInputPanel
import com.amrai.ui.textarea.header.tag.SkillTagDetails
import com.amrai.ui.textarea.lookup.action.AbstractLookupActionItem

class SkillLookupActionItem(
    private val skill: SkillDescriptor
) : AbstractLookupActionItem() {

    override val displayName: String = skill.title
    override val icon = AllIcons.Nodes.Plugin

    override fun setPresentation(element: LookupElement, presentation: LookupElementPresentation) {
        super.setPresentation(element, presentation)
        presentation.typeText = skill.description
    }

    override fun execute(project: Project, userInputPanel: UserInputPanel) {
        userInputPanel.addTag(SkillTagDetails(skill))
    }
}
