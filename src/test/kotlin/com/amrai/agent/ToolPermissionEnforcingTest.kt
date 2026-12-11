package com.amrai.agent

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.serialization.typeToken
import com.amrai.agent.tools.BashTool
import com.amrai.agent.tools.EditTool
import com.amrai.agent.tools.McpAgentToolMarker
import com.amrai.agent.tools.McpTool
import com.amrai.agent.tools.PermissionEnforcingTool
import com.amrai.agent.tools.ReadTool
import com.amrai.agent.tools.ToolPermissionDeniedException
import com.amrai.agent.tools.WriteTool
import com.amrai.settings.hooks.HookManager
import com.amrai.toolwindow.agent.ui.approval.ToolApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import testsupport.IntegrationTest
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicInteger

class ToolPermissionEnforcingTest : IntegrationTest() {

    fun testDenyPreventsExecutionAndApproval() {
        writeSettings(denyEntries = listOf("Write"))
        val tool = CountingTool(WriteTool.NAME)
        val approvals = AtomicInteger()

        assertThatThrownBy {
            runBlocking { enforce(tool) { approvals.incrementAndGet(); true }.execute(FakeArgs()) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)
            .hasMessageContaining("permissions.deny")

        assertThat(tool.executions.get()).isZero()
        assertThat(approvals.get()).isZero()
    }

    fun testAskApproveExecutesOnce() {
        writeSettings(askEntries = listOf("Write"))
        val tool = CountingTool(WriteTool.NAME)
        val approvals = AtomicInteger()

        runBlocking {
            enforce(tool) { approvals.incrementAndGet(); true }.execute(FakeArgs())
        }

        assertThat(tool.executions.get()).isEqualTo(1)
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testAskRejectSkipsExecution() {
        writeSettings(askEntries = listOf("Write"))
        val tool = CountingTool(WriteTool.NAME)
        val approvals = AtomicInteger()

        assertThatThrownBy {
            runBlocking { enforce(tool) { approvals.incrementAndGet(); false }.execute(FakeArgs()) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)

        assertThat(tool.executions.get()).isZero()
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testAllowExecutesWithoutApproval() {
        writeSettings(allowEntries = listOf("Write"))
        val tool = CountingTool(WriteTool.NAME)
        val approvals = AtomicInteger()

        runBlocking {
            enforce(tool) { approvals.incrementAndGet(); true }.execute(FakeArgs())
        }

        assertThat(tool.executions.get()).isEqualTo(1)
        assertThat(approvals.get()).isZero()
    }

    fun testNoneForWriteLikeToolAsksApproval() {
        writeSettings()
        val tool = CountingTool(WriteTool.NAME)
        val approvals = AtomicInteger()

        assertThatThrownBy {
            runBlocking {
                enforce(tool) { approvals.incrementAndGet(); false }.execute(FakeArgs())
            }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)

        assertThat(tool.executions.get()).isZero()
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testNoneForReadLikeToolDoesNotAsk() {
        writeSettings()
        val tool = CountingTool(ReadTool.NAME)
        val approvals = AtomicInteger()

        runBlocking {
            enforce(tool) { approvals.incrementAndGet(); false }.execute(FakeArgs())
        }

        assertThat(tool.executions.get()).isEqualTo(1)
        assertThat(approvals.get()).isZero()
    }

    fun testDenyTakesPriorityOverAllow() {
        writeSettings(allowEntries = listOf("Write"), denyEntries = listOf("Write"))
        val tool = CountingTool(WriteTool.NAME)

        assertThatThrownBy {
            runBlocking { enforce(tool) { true }.execute(FakeArgs()) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)

        assertThat(tool.executions.get()).isZero()
    }

    fun testMcpToolDeniedByRule() {
        writeSettings(denyEntries = listOf("mcp_tool"))
        val tool = CountingMcpTool("mcp_tool")

        assertThatThrownBy {
            runBlocking { enforce(tool) { true }.execute(JsonObject(emptyMap())) }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)

        assertThat(tool.executions.get()).isZero()
    }

    fun testMcpToolAsksByDefault() {
        writeSettings()
        val tool = CountingMcpTool("mcp_tool")
        val approvals = AtomicInteger()

        assertThatThrownBy {
            runBlocking {
                enforce(tool) { approvals.incrementAndGet(); false }
                    .execute(JsonObject(emptyMap()))
            }
        }.isInstanceOf(ToolPermissionDeniedException::class.java)

        assertThat(tool.executions.get()).isZero()
        assertThat(approvals.get()).isEqualTo(1)
    }

    fun testRegistryWrapsEveryBuiltInTool() {
        val registry = BuiltInToolRegistry.createSubagentRegistry(
            project = project,
            sessionId = "test-session-id",
            selected = setOf(ToolName.READ, ToolName.WRITE, ToolName.EDIT, ToolName.BASH),
            hookManager = HookManager(project),
            approveToolCall = { false }
        )

        assertThat(registry.tools).isNotEmpty()
        assertThat(registry.tools).allMatch { it is PermissionEnforcingTool }
        listOf(ReadTool.NAME, WriteTool.NAME, EditTool.NAME, BashTool.NAME).forEach { name ->
            assertThat(registry.getToolOrNull(name)).isInstanceOf(PermissionEnforcingTool::class.java)
        }
    }

    private fun <A : Any, R : Any> enforce(
        tool: Tool<A, R>,
        approve: suspend (ToolApprovalRequest) -> Boolean
    ): Tool<A, R> {
        @Suppress("UNCHECKED_CAST")
        return PermissionEnforcingTool.wrap(tool, project, approve) as Tool<A, R>
    }

    @Serializable
    private data class FakeArgs(val value: String = "value")

    private class CountingTool(private val toolName: String) : Tool<FakeArgs, String>(
        argsType = typeToken<FakeArgs>(),
        resultType = typeToken<String>(),
        name = toolName,
        description = "fake tool"
    ) {
        val executions = AtomicInteger()

        override suspend fun execute(args: FakeArgs): String {
            executions.incrementAndGet()
            return "ok"
        }
    }

    private class CountingMcpTool(private val toolName: String) : Tool<JsonObject, String>(
        argsType = typeToken<JsonObject>(),
        resultType = typeToken<String>(),
        descriptor = ToolDescriptor(toolName, "fake mcp tool")
    ), McpAgentToolMarker {
        val executions = AtomicInteger()

        override fun toDisplayArgs(args: JsonObject) = McpTool.Args(toolName = "inner")

        override suspend fun execute(args: JsonObject): String {
            executions.incrementAndGet()
            return "ok"
        }
    }

    private fun writeSettings(
        allowEntries: List<String> = emptyList(),
        askEntries: List<String> = emptyList(),
        denyEntries: List<String> = emptyList()
    ) {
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
    }
}
