package com.amrai.toolwindow.agent

import com.amrai.agent.ToolName
import kotlinx.serialization.json.Json
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class HistoricalRollbackCompatibilityTest {

    private val replayJson = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun check(toolName: ToolName, content: String) =
        HistoricalRollbackCompatibility.isSuccessfulResult(toolName, content, replayJson)

    // region Typed results (primary path)

    @Test
    fun `typed read result decodes success`() {
        val content = """
            {"type":"com.amrai.agent.tools.ReadTool.Result.Success","filePath":"/tmp/f.txt","content":"1\tline","lineCount":1,"truncated":false,"fileType":"TEXT"}
        """.trimIndent()

        assertThat(check(ToolName.READ, content)).isTrue()
    }

    @Test
    fun `typed read result decodes error`() {
        val content = """
            {"type":"com.amrai.agent.tools.ReadTool.Result.Error","filePath":"/tmp/f.txt","error":"File not found: /tmp/f.txt"}
        """.trimIndent()

        assertThat(check(ToolName.READ, content)).isFalse()
    }

    @Test
    fun `typed edit result decodes success`() {
        val content = """
            {"type":"com.amrai.agent.tools.EditTool.Result.Success","filePath":"/tmp/f.txt","replacementsMade":1,"message":"Successfully made 1 replacement","editLocations":[]}
        """.trimIndent()

        assertThat(check(ToolName.EDIT, content)).isTrue()
    }

    @Test
    fun `typed write result decodes error`() {
        val content = """
            {"type":"com.amrai.agent.tools.WriteTool.Result.Error","filePath":"/tmp/f.txt","error":"File is not writable"}
        """.trimIndent()

        assertThat(check(ToolName.WRITE, content)).isFalse()
    }

    // endregion

    // region READ fallback

    @Test
    fun `read fallback accepts plain content`() {
        assertThat(check(ToolName.READ, "1\tval x = 1\n2\tval y = 2")).isTrue()
    }

    @Test
    fun `read fallback rejects error prefix`() {
        assertThat(check(ToolName.READ, "Error reading file '/tmp/f.txt': File not found"))
            .isFalse()
    }

    @Test
    fun `read fallback rejects error marker anywhere in content`() {
        assertThat(check(ToolName.READ, "Some header\nError reading file '/tmp/f.txt': denied"))
            .isFalse()
    }

    @Test
    fun `read fallback rejects blank content`() {
        assertThat(check(ToolName.READ, "")).isFalse()
        assertThat(check(ToolName.READ, "   \n  ")).isFalse()
    }

    // endregion

    // region EDIT fallback

    @Test
    fun `edit fallback accepts success marker`() {
        val content = "Successfully edited file '/tmp/f.txt'\nMade 1 replacement"

        assertThat(check(ToolName.EDIT, content)).isTrue()
    }

    @Test
    fun `edit fallback accepts legacy success message`() {
        assertThat(check(ToolName.EDIT, "Successfully made 1 replacement")).isTrue()
    }

    @Test
    fun `edit fallback rejects error prefix`() {
        assertThat(check(ToolName.EDIT, "Error editing file '/tmp/f.txt': File not found"))
            .isFalse()
    }

    @Test
    fun `edit fallback rejects message without success marker`() {
        assertThat(check(ToolName.EDIT, "Something happened")).isFalse()
    }

    @Test
    fun `edit fallback rejects blank content`() {
        assertThat(check(ToolName.EDIT, "")).isFalse()
    }

    // endregion

    // region WRITE fallback

    @Test
    fun `write fallback accepts success message`() {
        assertThat(check(ToolName.WRITE, "File '/tmp/f.txt' File created successfully. 12 bytes written."))
            .isTrue()
        assertThat(check(ToolName.WRITE, "File '/tmp/f.txt' File overwritten successfully. 12 bytes written."))
            .isTrue()
    }

    @Test
    fun `write fallback rejects error prefix`() {
        assertThat(check(ToolName.WRITE, "Error writing file '/tmp/f.txt': File is not writable"))
            .isFalse()
    }

    @Test
    fun `write fallback rejects error message that mentions success wording`() {
        val content = "Error writing file '/tmp/f.txt': Failed to write file successfully"

        assertThat(check(ToolName.WRITE, content)).isFalse()
    }

    @Test
    fun `write fallback rejects generic successfully without write success marker`() {
        assertThat(check(ToolName.WRITE, "Operation completed successfully")).isFalse()
    }

    @Test
    fun `write fallback rejects blank content`() {
        assertThat(check(ToolName.WRITE, "")).isFalse()
    }

    // endregion

    // region Unsupported tools

    @Test
    fun `unsupported tool is never successful`() {
        assertThat(check(ToolName.BASH, "done")).isFalse()
    }

    // endregion
}
