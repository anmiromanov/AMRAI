package com.amrai.agent

import com.amrai.agent.tools.ReadTool
import com.amrai.settings.hooks.HookManager
import com.amrai.tokens.countTokens
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.io.File

class ReadToolOutlineTest : IntegrationTest() {

    private fun readTool() = ReadTool(project, "test-session-id", HookManager(project))

    private fun bigKotlinFile(): VirtualFile {
        val text = buildString {
            appendLine("class Big {")
            repeat(40) { index ->
                appendLine("    fun method$index(value: Int): Int {")
                appendLine("        val doubled = value * 2")
                appendLine("        return doubled + $index")
                appendLine("    }")
            }
            appendLine("}")
        }
        val file = File(project.basePath, "src/outline/Big.kt")
        file.parentFile.mkdirs()
        file.writeText(text)
        return LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)
            ?: error("Failed to refresh test file")
    }

    fun `test outline mode is much smaller than full content`() {
        val file = bigKotlinFile()
        val tool = readTool()

        val full = runBlocking { tool.execute(ReadTool.Args(file.path)) } as ReadTool.Result.Success
        val outline = runBlocking {
            tool.execute(ReadTool.Args(file.path, mode = "outline"))
        } as ReadTool.Result.Success

        assertThat(outline.mode).isEqualTo("outline")
        assertThat(outline.content).contains("method0")
        assertThat(outline.content).doesNotContain("doubled")
        assertThat(outline.symbolCount).isNotNull()

        val fullTokens = full.content.countTokens()
        val outlineTokens = outline.content.countTokens()
        assertThat(outlineTokens).isLessThan(fullTokens / 2)
    }

    fun `test signatures mode returns flat list`() {
        val file = bigKotlinFile()

        val result = runBlocking {
            readTool().execute(ReadTool.Args(file.path, mode = "signatures"))
        } as ReadTool.Result.Success

        assertThat(result.mode).isEqualTo("signatures")
        assertThat(result.content).contains("method0")
        assertThat(result.content.lines().none { it.startsWith("  ") }).isTrue()
    }

    fun `test default mode keeps previous behavior`() {
        val file = bigKotlinFile()

        val result = runBlocking {
            readTool().execute(ReadTool.Args(file.path))
        } as ReadTool.Result.Success

        assertThat(result.mode).isNull()
        assertThat(result.content).contains("class Big {")
        assertThat(result.content).contains("doubled")
        assertThat(result.content.lines().first()).startsWith("1\t")
    }

    fun `test offset and limit work with full mode`() {
        val file = bigKotlinFile()

        val result = runBlocking {
            readTool().execute(ReadTool.Args(file.path, offset = 2, limit = 3))
        } as ReadTool.Result.Success

        assertThat(result.startLine).isEqualTo(2)
        assertThat(result.lineCount).isEqualTo(3)
        assertThat(result.content.lines()).hasSize(3)
        assertThat(result.content.lines().first()).startsWith("2\t")
    }
}
