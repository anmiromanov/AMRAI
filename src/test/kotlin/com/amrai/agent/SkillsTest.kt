package com.amrai.agent

import com.intellij.openapi.components.service
import com.amrai.agent.strategy.buildSkillInstruction
import com.amrai.agent.tools.ConfirmingLoadSkillTool
import com.amrai.agent.tools.LoadSkillTool
import com.amrai.settings.hooks.HookManager
import com.amrai.settings.skills.SkillDiscoveryService
import com.amrai.ui.textarea.header.tag.SkillTagDetails
import com.amrai.ui.textarea.lookup.group.SkillsLookupGroupItem
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.io.File

class SkillsTest : IntegrationTest() {

    fun testDiscoversSkillFromFilesystemAndLoadsIt() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "kotlin-test-writer",
            content = """
                ---
                name: kotlin-test-writer
                title: Kotlin Test Writer
                description: Write focused Kotlin tests.
                ---
                
                # Kotlin Test Writer
                
                Always assert behavior and edge cases.
            """.trimIndent()
        )
        val discovered = project
            .service<SkillDiscoveryService>()
            .listSkills()
        assertThat(discovered).hasSize(1)
        assertThat(discovered.first())
            .extracting("name", "title", "description")
            .contains("kotlin-test-writer", "Kotlin Test Writer", "Write focused Kotlin tests.")
        project.service<AgentService>().clearPendingMessages("skills-session")

        val result = runBlocking {
            LoadSkillTool(project, "skills-session", HookManager(project))
                .execute(LoadSkillTool.Args("kotlin-test-writer"))
        }

        assertThat(result).isInstanceOf(LoadSkillTool.Result.Success::class.java)
        val queued = project.service<AgentService>().getPendingMessages("skills-session")
        assertThat(queued).hasSize(1)
        assertThat(queued.first().text).isEqualTo(
            """
            <loaded_skill>
            name: kotlin-test-writer
            title: Kotlin Test Writer
            description: Write focused Kotlin tests.
            source: .proxyai/skills/kotlin-test-writer/SKILL.md

            # Kotlin Test Writer

            Always assert behavior and edge cases.
            </loaded_skill>
        """.trimIndent()
        )
    }

    fun testLoadSkillReturnsErrorForUnknownSkill() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "style-guide",
            content = """
                ---
                name: style-guide
                description: Formatting rules.
                ---
                
                # Style Guide
                
                Prefer concise naming.
            """.trimIndent()
        )

        val result = runBlocking {
            LoadSkillTool(project, "skills-session", HookManager(project))
                .execute(LoadSkillTool.Args("missing-skill"))
        }

        assertThat(result).isInstanceOf(LoadSkillTool.Result.Error::class.java)
        val message = (result as LoadSkillTool.Result.Error).message
        assertThat(message).isEqualTo("Skill 'missing-skill' not found. Available skills: style-guide (Style Guide)")
    }

    fun testLoadSkillRequiresApprovalAndCanBeRejected() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "docs-style",
            content = """
                ---
                name: docs-style
                description: Documentation style rules.
                ---
                
                # Docs Style
                
                Keep examples concise.
            """.trimIndent()
        )
        project.service<AgentService>().clearPendingMessages("skills-session")
        val delegate = LoadSkillTool(project, "skills-session", HookManager(project))
        val tool = ConfirmingLoadSkillTool(delegate, project) { _, _ -> false }

        val result = runBlocking {
            tool.execute(LoadSkillTool.Args("docs-style"))
        }

        assertThat(result).isInstanceOf(LoadSkillTool.Result.Error::class.java)
        val error = result as LoadSkillTool.Result.Error
        assertThat(error.message).isEqualTo("User rejected loading skill 'docs-style'")
        val queued = project.service<AgentService>().getPendingMessages("skills-session")
        assertThat(queued).isEmpty()
    }

    fun testLoadSkillApprovalUsesSkillNameAndDescription() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "humanizer",
            content = """
                ---
                name: humanizer
                description: Remove signs of AI-generated writing.
                ---
                
                # Humanizer
                
                Rewrite text to sound natural.
            """.trimIndent()
        )
        var capturedTitle: String? = null
        var capturedDetails: String? = null
        val delegate = LoadSkillTool(project, "skills-session", HookManager(project))
        val tool = ConfirmingLoadSkillTool(delegate, project) { title, details ->
            capturedTitle = title
            capturedDetails = details
            false
        }

        runBlocking {
            tool.execute(LoadSkillTool.Args("humanizer"))
        }

        assertThat(capturedTitle).isEqualTo("Load skill humanizer into context")
        assertThat(capturedDetails).isEqualTo("Remove signs of AI-generated writing.")
    }

    fun testSkillDiscoveryParsesMultilineFrontmatterDescription() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "multiline",
            content = """
                ---
                name: multiline
                description: |
                  First line.
                  Second line.
                ---
                
                # Multi
                
                Body.
            """.trimIndent()
        )

        val skill = project.service<SkillDiscoveryService>()
            .listSkills()
            .firstOrNull { it.name == "multiline" }

        assertThat(skill).isNotNull
        assertThat(skill!!.description).isEqualTo("First line.\nSecond line.")
    }

    fun testSkillLookupGroupAndAgentInstruction() {
        clearSkillsDirectory()
        writeSkillFile(
            folder = "kotlin-test-writer",
            content = """
                ---
                name: kotlin-test-writer
                title: Kotlin Test Writer
                description: Write focused Kotlin tests.
                ---
                
                # Kotlin Test Writer
            """.trimIndent()
        )
        val skill = project.service<SkillDiscoveryService>().listSkills().single()

        val group = SkillsLookupGroupItem(project)
        assertThat(group.enabled).isTrue()
        assertThat(runBlocking { group.getLookupItems("kotlin") }.map { it.displayName })
            .containsExactly("Kotlin Test Writer")
        assertThat(runBlocking { group.getLookupItems("no-match") }).isEmpty()

        val instruction = buildSkillInstruction(listOf(SkillTagDetails(skill)))
        assertThat(instruction).contains("LoadSkill", "kotlin-test-writer", "Kotlin Test Writer")

        // Same skill added twice must collapse to a single chip.
        assertThat(SkillTagDetails(skill)).isEqualTo(SkillTagDetails(skill))
    }

    private fun clearSkillsDirectory() {
        val skillsDir = File(project.basePath, ".proxyai/skills")
        if (skillsDir.exists()) {
            skillsDir.deleteRecursively()
        }
    }

    private fun writeSkillFile(folder: String, content: String): File {
        val skillFile = File(project.basePath, ".proxyai/skills/$folder/SKILL.md")
        skillFile.parentFile.mkdirs()
        skillFile.writeText(content)
        return skillFile
    }
}
