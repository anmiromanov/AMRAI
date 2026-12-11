package com.amrai.settings

import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.io.File

class ProxyAISettingsServiceTest : IntegrationTest() {

    fun testAddPermissionRuleAppearsInAllowList() {
        writeSettings()
        val service = ProxyAISettingsService(project)

        assertThat(service.addPermissionRule("Bash", "git status")).isTrue()

        assertThat(service.getSettings().permissions.allow).contains("Bash(git status)")
        assertThat(settingsFile().readText()).contains("Bash(git status)")
    }

    fun testDuplicateRuleIsAddedOnce() {
        writeSettings()
        val service = ProxyAISettingsService(project)

        service.addPermissionRule("Bash", "git status")
        service.addPermissionRule("Bash", "git status")

        val occurrences = settingsFile().readText().split("Bash(git status)").size - 1
        assertThat(occurrences).isEqualTo(1)
    }

    fun testDenyRuleHasPriorityOverAllow() {
        writeSettings(denyEntries = listOf("Bash(git push *)"))
        val service = ProxyAISettingsService(project)

        assertThat(service.addPermissionRule("Bash", "git push origin main")).isFalse()

        assertThat(service.getSettings().permissions.allow).isEmpty()
        assertThat(service.evaluateToolPermission("Bash", listOf("git push origin main")))
            .isEqualTo(ToolPermissionPolicy.Decision.DENY)
    }

    fun testAddedRuleAllowsExactTargetOnly() {
        writeSettings()
        val service = ProxyAISettingsService(project)

        service.addPermissionRule("Bash", "git status")

        assertThat(service.evaluateToolPermission("Bash", listOf("git status")))
            .isEqualTo(ToolPermissionPolicy.Decision.ALLOW)
        assertThat(service.evaluateToolPermission("Bash", listOf("git push")))
            .isEqualTo(ToolPermissionPolicy.Decision.NONE)
    }

    private fun settingsFile(): File = File(project.basePath, ".proxyai/settings.json")

    private fun writeSettings(denyEntries: List<String> = emptyList()) {
        val denyJson = denyEntries.joinToString(",") { "\"$it\"" }
        val file = settingsFile()
        file.parentFile.mkdirs()
        file.writeText(
            """{"ignore":[],"permissions":{"allow":[],"ask":[],"deny":[$denyJson]},"hooks":{}}"""
        )
    }
}
