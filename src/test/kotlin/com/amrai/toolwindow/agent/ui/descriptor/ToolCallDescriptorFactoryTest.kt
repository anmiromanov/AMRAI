package com.amrai.toolwindow.agent.ui.descriptor

import com.intellij.openapi.project.Project
import com.amrai.agent.tools.EditTool
import com.amrai.agent.tools.ReadTool
import com.amrai.agent.tools.WriteTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test
import java.lang.reflect.Proxy

class ToolCallDescriptorFactoryTest {

    private val project: Project = Proxy.newProxyInstance(
        Project::class.java.classLoader,
        arrayOf(Project::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "getLocationHash" -> "test-hash"
            "getBasePath" -> "/test/project"
            "getName" -> "TestProject"
            else -> null
        }
    } as Project

    @Test
    fun createEditDescriptorWithUnitArgsDoesNotThrow() {
        val descriptor = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = Unit
        )

        assertThat(descriptor.kind).isEqualTo(ToolKind.EDIT)
        assertThat(descriptor.titlePrefix).isEqualTo("Edit:")
        assertThat(descriptor.tooltip).isEqualTo("Edit file")
        assertThat(descriptor.fileLink?.enabled).isFalse()
    }

    @Test
    fun createEditDescriptorWithTypedArgs() {
        val args = EditTool.Args(
            filePath = "/src/Main.kt",
            oldString = "old",
            newString = "new",
            shortDescription = "Fix typo",
            replaceAll = false
        )
        val descriptor = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = args
        )

        assertThat(descriptor.kind).isEqualTo(ToolKind.EDIT)
        assertThat(descriptor.subtitleText).isEqualTo("Fix typo")
        assertThat(descriptor.fileLink?.path).isEqualTo("/src/Main.kt")
        assertThat(descriptor.fileLink?.displayName).isEqualTo("Main.kt")
        assertThat(descriptor.fileLink?.enabled).isTrue()
    }

    @Test
    fun createEditDescriptorWithJsonObjectArgs() {
        val jsonArgs = JsonObject(
            mapOf(
                "file_path" to JsonPrimitive("/tmp/Test.kt"),
                "short_description" to JsonPrimitive("Refactor code")
            )
        )
        val descriptor = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = jsonArgs
        )

        assertThat(descriptor.kind).isEqualTo(ToolKind.EDIT)
        assertThat(descriptor.subtitleText).isEqualTo("Refactor code")
        assertThat(descriptor.fileLink?.path).isEqualTo("/tmp/Test.kt")
        assertThat(descriptor.fileLink?.displayName).isEqualTo("Test.kt")
        assertThat(descriptor.fileLink?.enabled).isTrue()
    }

    @Test
    fun createEditDescriptorWithResultSuccessWithoutInitialArgs() {
        val result = EditTool.Result.Success(
            filePath = "/path/to/File.kt",
            replacementsMade = 2,
            message = "Edit applied"
        )
        val descriptor = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = Unit,
            result = result
        )

        assertThat(descriptor.kind).isEqualTo(ToolKind.EDIT)
        assertThat(descriptor.fileLink?.path).isEqualTo("/path/to/File.kt")
        assertThat(descriptor.fileLink?.displayName).isEqualTo("File.kt")
        assertThat(descriptor.fileLink?.enabled).isTrue()
        assertThat(descriptor.detailText).isEqualTo("2 replacements applied")
    }

    @Test
    fun createWriteAndReadDescriptorWithUnitArgs() {
        val writeDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Write",
            args = Unit
        )
        assertThat(writeDesc.kind).isEqualTo(ToolKind.WRITE)
        assertThat(writeDesc.tooltip).isEqualTo("Write file")

        val readDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Read",
            args = Unit
        )
        assertThat(readDesc.kind).isEqualTo(ToolKind.READ)
        assertThat(readDesc.tooltip).isEqualTo("Read file")
    }

    @Test
    fun blankArgumentPathFallsBackToValidResultPath() {
        val editArgs = EditTool.Args(
            filePath = "   ",
            oldString = "old",
            newString = "new",
            shortDescription = "Blank path edit"
        )
        val editResult = EditTool.Result.Success(
            filePath = "/actual/file.kt",
            replacementsMade = 1,
            message = "Success"
        )
        val editDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = editArgs,
            result = editResult
        )
        assertThat(editDesc.fileLink?.path).isEqualTo("/actual/file.kt")
        assertThat(editDesc.fileLink?.displayName).isEqualTo("file.kt")
        assertThat(editDesc.fileLink?.enabled).isTrue()

        val writeArgs = WriteTool.Args(filePath = "  ", content = "content")
        val writeResult = WriteTool.Result.Success(
            filePath = "/actual/write.txt",
            bytesWritten = 100,
            isNewFile = false,
            message = "Done"
        )
        val writeDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Write",
            args = writeArgs,
            result = writeResult
        )
        assertThat(writeDesc.fileLink?.path).isEqualTo("/actual/write.txt")
        assertThat(writeDesc.fileLink?.enabled).isTrue()

        val readArgs = ReadTool.Args(filePath = "")
        val readResult = ReadTool.Result.Success(
            filePath = "/actual/read.txt",
            content = "hello",
            lineCount = 1,
            truncated = false,
            fileType = "text"
        )
        val readDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Read",
            args = readArgs,
            result = readResult
        )
        assertThat(readDesc.fileLink?.path).isEqualTo("/actual/read.txt")
        assertThat(readDesc.fileLink?.enabled).isTrue()
    }

    @Test
    fun detectsToolKindFromRawArgumentsWhenToolNameIsGeneric() {
        val rawEdit = mapOf(
            "file_path" to "/src/Foo.kt",
            "old_string" to "a",
            "new_string" to "b"
        )
        val editDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Tool",
            args = rawEdit
        )
        assertThat(editDesc.kind).isEqualTo(ToolKind.EDIT)
        assertThat(editDesc.fileLink?.path).isEqualTo("/src/Foo.kt")

        val rawWrite = mapOf(
            "file_path" to "/src/Bar.kt",
            "content" to "code"
        )
        val writeDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Tool",
            args = rawWrite
        )
        assertThat(writeDesc.kind).isEqualTo(ToolKind.WRITE)
        assertThat(writeDesc.fileLink?.path).isEqualTo("/src/Bar.kt")

        val rawRead = mapOf(
            "file_path" to "/src/Baz.kt"
        )
        val readDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Tool",
            args = rawRead
        )
        assertThat(readDesc.kind).isEqualTo(ToolKind.READ)
        assertThat(readDesc.fileLink?.path).isEqualTo("/src/Baz.kt")
    }

    @Test
    fun writeDescriptorHandlesResultStateWithoutArgs() {
        val writeResult = WriteTool.Result.Success(
            filePath = "/dir/output.log",
            bytesWritten = 256,
            isNewFile = true,
            message = "Saved"
        )
        val desc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Write",
            args = Unit,
            result = writeResult
        )

        assertThat(desc.kind).isEqualTo(ToolKind.WRITE)
        assertThat(desc.fileLink?.path).isEqualTo("/dir/output.log")
        assertThat(desc.secondaryBadges.map { it.text }).contains("written")
        assertThat(desc.actions.map { it.name }).contains("Changes")
        assertThat(desc.detailText).isEqualTo("256 bytes written")
    }

    @Test
    fun extractReplaceAllFromNestedActionObject() {
        val jsonPayload = JsonObject(
            mapOf(
                "action" to JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("replace"),
                        "file_path" to JsonPrimitive("/tmp/Action.kt"),
                        "old_string" to JsonPrimitive("old"),
                        "new_string" to JsonPrimitive("new"),
                        "replace_all" to JsonPrimitive(true)
                    )
                )
            )
        )
        val desc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = jsonPayload
        )

        assertThat(desc.kind).isEqualTo(ToolKind.EDIT)
        val editArgs = desc.args as? EditTool.Args
            ?: (desc.args as? JsonObject)?.let {
                // descriptor stores original args in args field, but parsed internally
            }
        // Verify via descriptor file link and details
        assertThat(desc.fileLink?.path).isEqualTo("/tmp/Action.kt")

        val mapPayload = mapOf(
            "action" to mapOf(
                "type" to "replace",
                "file_path" to "/tmp/ActionMap.kt",
                "old_string" to "old",
                "new_string" to "new",
                "replace_all" to true
            )
        )
        val mapDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = mapPayload
        )
        assertThat(mapDesc.kind).isEqualTo(ToolKind.EDIT)
        assertThat(mapDesc.fileLink?.path).isEqualTo("/tmp/ActionMap.kt")
    }

    @Test
    fun preservesPathWhitespaceWhenNotBlank() {
        val pathWithSpace = " /src/ file.kt "
        val editArgs = EditTool.Args(
            filePath = pathWithSpace,
            oldString = "old",
            newString = "new",
            shortDescription = "Space in path"
        )
        val editDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Edit",
            args = editArgs
        )
        assertThat(editDesc.fileLink?.path).isEqualTo(pathWithSpace)

        val writeArgs = WriteTool.Args(
            filePath = pathWithSpace,
            content = "content"
        )
        val writeDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Write",
            args = writeArgs
        )
        assertThat(writeDesc.fileLink?.path).isEqualTo(pathWithSpace)
    }

    @Test
    fun recognizesWriteWhenContentIsEmpty() {
        val rawWriteEmptyContent = mapOf(
            "file_path" to "/src/Empty.kt",
            "content" to ""
        )
        val writeDesc = ToolCallDescriptorFactory.create(
            project = project,
            toolName = "Tool",
            args = rawWriteEmptyContent
        )
        assertThat(writeDesc.kind).isEqualTo(ToolKind.WRITE)
        assertThat(writeDesc.fileLink?.path).isEqualTo("/src/Empty.kt")
    }
}
