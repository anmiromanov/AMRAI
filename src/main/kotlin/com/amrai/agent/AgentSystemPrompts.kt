package com.amrai.agent

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.amrai.settings.models.ModelCatalog
import com.amrai.settings.models.ModelSelection
import com.amrai.settings.service.ServiceType
import com.amrai.settings.skills.SkillDiscoveryService
import com.amrai.settings.skills.SkillPromptFormatter
import com.amrai.util.file.FileUtil
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal object AgentSystemPrompts {
    private const val WORKING_DIRECTORY_TOKEN = "{{WORKING_DIRECTORY}}"
    private const val CURRENT_DATE_TOKEN = "{{CURRENT_DATE}}"

    private const val OPENAI_KEY = "openai"
    private const val GEMINI_KEY = "gemini"
    private const val ANTHROPIC_KEY = "anthropic"

    private val openAiPrompt: String by lazy { loadPrompt("/prompts/agent/openai.txt") }
    private val geminiPrompt: String by lazy { loadPrompt("/prompts/agent/google.txt") }
    private val anthropicPrompt: String by lazy { loadPrompt("/prompts/agent/anthropic.txt") }

    internal const val PLAN_MODE_SECTION = """# Plan Mode
You are in read-only plan mode. Do not create, edit, delete, move or rename
files. Do not run commands that mutate state. Investigate the codebase,
then produce a concrete step-by-step plan with file references and risks."""

    fun createSystemPrompt(
        project: Project,
        provider: ServiceType,
        modelSelection: ModelSelection?,
        planMode: Boolean = false,
    ): String {
        val projectPath = project.basePath
        val base = when (provider) {
            ServiceType.PROXYAI -> createProxyAiSystemPrompt(modelSelection, projectPath)
            ServiceType.OPENAI -> createOpenAiSystemPrompt(projectPath)
            ServiceType.GOOGLE -> createGeminiSystemPrompt(projectPath)
            ServiceType.CUSTOM_OPENAI -> {
                val modelId = modelSelection?.model?.lowercase().orEmpty()
                if (modelId.startsWith("claude")) {
                    createAnthropicSystemPrompt(projectPath)
                } else {
                    createOpenAiSystemPrompt(projectPath)
                }
            }
            ServiceType.DEEPSEEK -> createOpenAiSystemPrompt(projectPath)
            else -> createAnthropicSystemPrompt(projectPath)
        }
        val sections = buildList {
            add(base)
            if (planMode) add(PLAN_MODE_SECTION)
            add(buildSkillsSection(project))
        }.filter { it.isNotBlank() }
        return sections.joinToString("\n\n")
    }

    private fun createProxyAiSystemPrompt(
        modelSelection: ModelSelection?,
        projectPath: String?
    ): String {
        val modelId = modelSelection?.model
        return if (modelId == ModelCatalog.PROXYAI_AUTO || modelId?.startsWith("claude") == true) {
            createAnthropicSystemPrompt(projectPath)
        } else {
            createOpenAiSystemPrompt(projectPath)
        }
    }

    private fun createOpenAiSystemPrompt(projectPath: String? = null): String {
        return renderPrompt(OPENAI_KEY, projectPath)
    }

    private fun createGeminiSystemPrompt(projectPath: String? = null): String {
        return renderPrompt(GEMINI_KEY, projectPath)
    }

    private fun createAnthropicSystemPrompt(projectPath: String? = null): String {
        return renderPrompt(ANTHROPIC_KEY, projectPath)
    }

    private fun renderPrompt(key: String, projectPath: String?): String {
        val workingDirectory = projectPath ?: "unknown"
        val currentDate = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        return getPrompt(key)
            .replace(WORKING_DIRECTORY_TOKEN, workingDirectory)
            .replace(CURRENT_DATE_TOKEN, currentDate)
    }

    private fun getPrompt(key: String): String {
        return when (key) {
            OPENAI_KEY -> openAiPrompt
            GEMINI_KEY -> geminiPrompt
            ANTHROPIC_KEY -> anthropicPrompt
            else -> error("Unknown system prompt key: $key")
        }
    }

    private fun loadPrompt(path: String): String {
        return FileUtil.getResourceContent(path).trimEnd()
    }

    private fun buildSkillsSection(project: Project): String {
        val skills = project.service<SkillDiscoveryService>().listSkills()
        if (skills.isEmpty()) return ""
        return SkillPromptFormatter.formatForSystemPrompt(skills)
    }
}
