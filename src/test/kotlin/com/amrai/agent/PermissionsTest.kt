package com.amrai.agent

import ai.koog.agents.core.tools.Tool
import com.amrai.agent.tools.BashTool
import com.amrai.agent.tools.EditTool
import com.amrai.agent.tools.PermissionEnforcingTool
import com.amrai.agent.tools.ReadTool
import com.amrai.agent.tools.ToolPermissionDeniedException
import com.amrai.agent.tools.WriteTool
import com.amrai.settings.ProxyAISettingsService
import com.amrai.settings.hooks.HookManager
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import testsupport.IntegrationTest
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicInteger

class PermissionsTest : IntegrationTest() {

    fun testReadAskRejectsWithoutReading() {
        val file = File(project.basePath, "blocked-read.txt").apply { writeText("secret") }
        writeSettings(askEntries = listOf("Read(blocked-read.txt)"))
        val approvals = AtomicInteger()

        val tool = enforce(ReadTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            false
        }

        assertThatThrownBy {
            runBlocking { seedToolContext(); tool.execute(ReadTool.Args(file.absolutePath)) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testReadAskApproveReadsOnce() {
        val file = File(project.basePath, "read-me.txt").apply { writeText("content") }
        writeSettings(askEntries = listOf("Read(./read-me.txt)"))
        val approvals = AtomicInteger()

        val tool = enforce(ReadTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            true
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(ReadTool.Args(file.absolutePath))
        }

        assertThat(result).isInstanceOf(ReadTool.Result.Success::class.java)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testReadDenyRuleBlocksWithoutApproval() {
        val file = File(project.basePath, "denied-read.txt").apply { writeText("secret") }
        writeSettings(denyEntries = listOf("Read(denied-read.txt)"))
        val approvals = AtomicInteger()

        val tool = enforce(ReadTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            true
        }

        assertThatThrownBy {
            runBlocking { seedToolContext(); tool.execute(ReadTool.Args(file.absolutePath)) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
            .hasMessageContaining("permissions.deny")
        assertThat(approvals.get()).isZero()
    }

    fun testReadAllowRuleSkipsApproval() {
        val file = File(project.basePath, "src/main/kotlin/allowed.txt").apply {
            parentFile.mkdirs()
            writeText("ok")
        }
        writeSettings(allowEntries = listOf("Read(./src/**)"))
        val approvals = AtomicInteger()

        val tool = enforce(ReadTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            false
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(ReadTool.Args(file.absolutePath))
        }

        assertThat(result).isInstanceOf(ReadTool.Result.Success::class.java)
        assertThat(approvals.get()).isZero()
    }

    fun testWriteAllowRuleSkipsApproval() {
        val file = File(project.basePath, "allowed-write.txt")
        writeSettings(allowEntries = listOf("Write"))
        val approvals = AtomicInteger()

        val tool = enforce(WriteTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            false
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(WriteTool.Args(file.absolutePath, "written"))
        }

        assertThat(result).isInstanceOf(WriteTool.Result.Success::class.java)
        assertThat(file.readText()).isEqualTo("written")
        assertThat(approvals.get()).isZero()
    }

    fun testWriteAskShowsSingleApproval() {
        val file = File(project.basePath, "asked-write.txt")
        writeSettings(askEntries = listOf("Write"))
        val approvals = AtomicInteger()

        val tool = enforce(WriteTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            true
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(WriteTool.Args(file.absolutePath, "written"))
        }

        assertThat(result).isInstanceOf(WriteTool.Result.Success::class.java)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testEditAskShowsSingleApproval() {
        val file = File(project.basePath, "edit-me.txt").apply { writeText("old text") }
        writeSettings(askEntries = listOf("Edit"))
        val approvals = AtomicInteger()

        val tool = enforce(EditTool(project, "test-session-id", HookManager(project))) {
            approvals.incrementAndGet()
            true
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(
                EditTool.Args(
                    filePath = file.absolutePath,
                    oldString = "old text",
                    newString = "new text",
                    shortDescription = "replace text"
                )
            )
        }

        assertThat(result).isInstanceOf(EditTool.Result.Success::class.java)
        assertThat((result as EditTool.Result.Success).replacementsMade).isEqualTo(1)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testBashAllowRuleSkipsApproval() {
        writeSettings(allowEntries = listOf("Bash(echo *)"))
        val approvals = AtomicInteger()

        val tool = enforce(
            BashTool(project, "test-session-id", HookManager(project))
        ) {
            approvals.incrementAndGet()
            false
        }
        val result = runBlocking {
            seedToolContext()
            tool.execute(BashTool.Args(command = "echo OK", description = "echo"))
        }

        assertThat(result.exitCode).isEqualTo(0)
        assertThat(result.output.trim()).isEqualTo("OK")
        assertThat(approvals.get()).isZero()
    }

    fun testBashAskWhenNoRuleMatches() {
        writeSettings()
        val approvals = AtomicInteger()

        val tool = enforce(
            BashTool(project, "test-session-id", HookManager(project))
        ) {
            approvals.incrementAndGet()
            false
        }

        assertThatThrownBy {
            runBlocking {
                seedToolContext()
                tool.execute(BashTool.Args(command = "rm -rf tmp-dir", description = "remove"))
            }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testDenyTakesPriorityOverAllow() {
        writeSettings(
            allowEntries = listOf("Bash(git *)"),
            denyEntries = listOf("Bash(git push *)")
        )
        val approvals = AtomicInteger()

        val tool = enforce(
            BashTool(project, "test-session-id", HookManager(project))
        ) {
            approvals.incrementAndGet()
            true
        }

        assertThatThrownBy {
            runBlocking {
                seedToolContext()
                tool.execute(BashTool.Args(command = "git push origin main", description = "push"))
            }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
        assertThat(approvals.get()).isZero()
    }

    fun testAlwaysAllowRuleSkipsApprovalForExactCommandOnly() {
        writeSettings()
        ProxyAISettingsService(project).addPermissionRule("Bash", "echo OK")
        val approvals = AtomicInteger()

        val tool = enforce(
            BashTool(project, "test-session-id", HookManager(project))
        ) {
            approvals.incrementAndGet()
            false
        }

        val allowed = runBlocking {
            seedToolContext()
            tool.execute(BashTool.Args(command = "echo OK", description = "echo"))
        }
        assertThat(allowed.exitCode).isEqualTo(0)
        assertThat(approvals.get()).isZero()

        assertThatThrownBy {
            runBlocking {
                tool.execute(BashTool.Args(command = "echo OTHER", description = "echo"))
            }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
        assertThat(approvals.get()).isEqualTo(1)
    }

    private fun <A : Any, R : Any> enforce(
        tool: Tool<A, R>,
        approve: suspend (ToolApprovalRequest) -> Boolean
    ): Tool<A, R> {
        @Suppress("UNCHECKED_CAST")
        return PermissionEnforcingTool.wrap(tool, project, approve) as Tool<A, R>
    }

    private fun writeSettings(
        allowEntries: List<String> = emptyList(),
        askEntries: List<String> = emptyList(),
        denyEntries: List<String> = emptyList()
    ): File {
        val allowJson = allowEntries.joinToString(",") { "\"$it\"" }
        val askJson = askEntries.joinToString(",") { "\"$it\"" }
        val denyJson = denyEntries.joinToString(",") { "\"$it\"" }
        val file = File(project.basePath, ".proxyai/settings.json")
        file.parentFile.mkdirs()
        file.writeText("""{"ignore":[],"permissions":{"allow":[$allowJson],"ask":[$askJson],"deny":[$denyJson]},"hooks":{}}""")
        Files.setLastModifiedTime(
            file.toPath(),
            FileTime.fromMillis(System.currentTimeMillis() + 1000)
        )
        return file
    }

    private fun seedToolContext() {
        ToolRunContext.register(
            sessionId = "test-session-id",
            toolId = "test-tool-id"
        )
    }
}
