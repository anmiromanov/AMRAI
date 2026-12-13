package com.amrai.ui.textarea.lookup.group

import com.intellij.icons.AllIcons
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.settings.skills.SkillDiscoveryService
import com.amrai.ui.textarea.lookup.LookupActionItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SkillsLookupGroupItem(private val project: Project) : AbstractLookupGroupItem() {

    override val displayName: String = "Skills"
    override val icon = AllIcons.Nodes.Plugin

    override val enabled: Boolean
        get() = project.service<SkillDiscoveryService>().hasSkillsDirectory()

    override suspend fun getLookupItems(searchText: String): List<LookupActionItem> {
        val skills = withContext(Dispatchers.Default) {
            project.service<SkillDiscoveryService>().listSkills()
        }
        return skills
            .filter { skill ->
                searchText.isEmpty() ||
                        skill.title.contains(searchText, ignoreCase = true) ||
                        skill.name.contains(searchText, ignoreCase = true) ||
                        skill.description.contains(searchText, ignoreCase = true)
            }
            .map { SkillLookupActionItem(it) }
    }
}
