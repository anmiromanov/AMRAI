package com.amrai.agent.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.serialization.typeToken
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.settings.skills.SkillDiscoveryService

/**
 * Keeps the informational skill-load confirmation; permission dialogs are handled by
 * [PermissionEnforcingTool].
 */
class ConfirmingLoadSkillTool(
    private val delegate: LoadSkillTool,
    private val project: Project,
    private val approve: suspend (name: String, details: String) -> Boolean
) : Tool<LoadSkillTool.Args, LoadSkillTool.Result>(
    argsType = typeToken<LoadSkillTool.Args>(),
    resultType = typeToken<LoadSkillTool.Result>(),
    name = delegate.name,
    description = delegate.descriptor.description
) {

    override suspend fun execute(args: LoadSkillTool.Args): LoadSkillTool.Result {
        val requested = args.skillName.trim()
        val skill = project.service<SkillDiscoveryService>().listSkills().firstOrNull {
            it.name.equals(requested, ignoreCase = true) ||
                    it.title.equals(requested, ignoreCase = true)
        }
        if (skill != null) {
            val promptTitle = "Load skill ${skill.name} into context"
            val ok = approve(promptTitle, skill.description)
            if (!ok) {
                return LoadSkillTool.Result.Error("User rejected loading skill '${skill.name}'")
            }
        }
        return delegate.execute(args)
    }
}
