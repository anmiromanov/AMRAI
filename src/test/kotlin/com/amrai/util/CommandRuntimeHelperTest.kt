package com.amrai.util

import com.intellij.openapi.util.SystemInfo
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandRuntimeHelperTest {

    @Test
    fun `resolveWindowsExecutable finds cmd shim by command name using PATHEXT order`() {
        val bin = Files.createTempDirectory("acp-pathtext")
        Files.createFile(bin.resolve("opencode.cmd"))
        Files.createFile(bin.resolve("opencode.exe"))

        val resolved = CommandRuntimeHelper.resolveWindowsExecutable(
            command = "opencode",
            pathDirectories = listOf(bin.toString()),
            executableExtensions = listOf(".exe", ".cmd")
        )

        assertEquals(bin.resolve("opencode.exe").toAbsolutePath().toString(), resolved)
    }

    @Test
    fun `resolveWindowsExecutable prefers PATHEXT shim over extensionless file`() {
        val bin = Files.createTempDirectory("acp-pathtext-extensionless")
        Files.createFile(bin.resolve("opencode"))
        Files.createFile(bin.resolve("opencode.cmd"))

        val resolved = CommandRuntimeHelper.resolveWindowsExecutable(
            command = "opencode",
            pathDirectories = listOf(bin.toString()),
            executableExtensions = listOf(".exe", ".cmd")
        )

        assertEquals(bin.resolve("opencode.cmd").toAbsolutePath().toString(), resolved)
    }

    @Test
    fun `resolveWindowsExecutable finds bat shim when only bat exists`() {
        val bin = Files.createTempDirectory("acp-pathtext-bat")
        Files.createFile(bin.resolve("legacy.bat"))

        val resolved = CommandRuntimeHelper.resolveWindowsExecutable(
            command = "legacy",
            pathDirectories = listOf(bin.toString()),
            executableExtensions = listOf(".exe", ".bat", ".cmd")
        )

        assertEquals(bin.resolve("legacy.bat").toAbsolutePath().toString(), resolved)
    }

    @Test
    fun `resolveWindowsExecutable does not append extension twice`() {
        val bin = Files.createTempDirectory("acp-pathtext-explicit")
        Files.createFile(bin.resolve("opencode.cmd"))

        val resolved = CommandRuntimeHelper.resolveWindowsExecutable(
            command = "opencode.cmd",
            pathDirectories = listOf(bin.toString()),
            executableExtensions = listOf(".exe", ".cmd")
        )

        assertEquals(bin.resolve("opencode.cmd").toAbsolutePath().toString(), resolved)
    }

    @Test
    fun `resolveWindowsExecutable handles absolute paths with spaces`() {
        val directory = Files.createTempDirectory("acp tools with space")
        val script = Files.createFile(directory.resolve("opencode.cmd"))

        val byFullName = CommandRuntimeHelper.resolveWindowsExecutable(
            command = script.toAbsolutePath().toString(),
            pathDirectories = emptyList(),
            executableExtensions = listOf(".exe", ".cmd")
        )
        val withoutExtension = CommandRuntimeHelper.resolveWindowsExecutable(
            command = script.toAbsolutePath().toString().removeSuffix(".cmd"),
            pathDirectories = emptyList(),
            executableExtensions = listOf(".exe", ".cmd")
        )

        assertEquals(script.toAbsolutePath().toString(), byFullName)
        assertEquals(script.toAbsolutePath().toString(), withoutExtension)
    }

    @Test
    fun `buildProcessCommand wraps cmd scripts through cmd exe on Windows`() {
        val command = CommandRuntimeHelper.buildProcessCommand(
            command = "C:\\Program Files\\nodejs\\npx.cmd",
            args = listOf("-y", "@zed-industries/codex-acp"),
            isWindows = true
        )

        assertTrue(command.requiresWindowsShell)
        assertTrue(File(command.executable).name.equals("cmd.exe", ignoreCase = true))
        assertEquals(listOf("/d", "/s", "/c"), command.arguments.take(3))
        assertEquals(
            "\"\"C:\\Program Files\\nodejs\\npx.cmd\" -y @zed-industries/codex-acp\"",
            command.arguments[3]
        )
    }

    @Test
    fun `buildProcessCommand keeps exe commands direct on Windows`() {
        val command = CommandRuntimeHelper.buildProcessCommand(
            command = "C:\\Program Files\\nodejs\\node.exe",
            args = listOf("--version"),
            isWindows = true
        )

        assertFalse(command.requiresWindowsShell)
        assertEquals("C:\\Program Files\\nodejs\\node.exe", command.executable)
        assertEquals(listOf("--version"), command.arguments)
    }

    @Test
    fun `buildProcessCommand keeps cmd scripts direct on non-Windows systems`() {
        val command = CommandRuntimeHelper.buildProcessCommand(
            command = "/usr/local/bin/opencode.cmd",
            args = listOf("acp"),
            isWindows = false
        )

        assertFalse(command.requiresWindowsShell)
        assertEquals("/usr/local/bin/opencode.cmd", command.executable)
        assertEquals(listOf("acp"), command.arguments)
    }

    @Test
    fun `buildWindowsBatchCommandLine quotes arguments with spaces and shell characters`() {
        val commandLine = CommandRuntimeHelper.buildWindowsBatchCommandLine(
            command = "C:\\Program Files\\opencode\\opencode.cmd",
            args = listOf("acp", "hello world", "a^b&c", "plain")
        )

        assertEquals(
            "\"\"C:\\Program Files\\opencode\\opencode.cmd\" acp \"hello world\" \"a^b&c\" plain\"",
            commandLine
        )
    }

    @Test
    fun `startProcess launches cmd script with spaces in path`() {
        if (!SystemInfo.isWindows) {
            return
        }

        val directory = Files.createTempDirectory("acp cmd launch with space")
        val script = directory.resolve("args.cmd")
        Files.writeString(
            script,
            """
            @echo off
            echo ARG1=[%1]
            echo ARG2=[%2]
            """.trimIndent()
        )

        val command = CommandRuntimeHelper.buildProcessCommand(
            command = script.toAbsolutePath().toString(),
            args = listOf("hello world", "plain"),
            isWindows = true
        )
        val process = CommandRuntimeHelper.startProcess(
            command = command,
            cwd = directory,
            env = System.getenv(),
            redirectErrorStream = true
        )
        val output = process.inputStream.bufferedReader().use { it.readText() }

        assertEquals(0, process.waitFor())
        assertTrue(output.contains("ARG1=[\"hello world\"]"), output)
        assertTrue(output.contains("ARG2=[plain]"), output)
    }
}
