package com.amrai.util

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.io.File
import java.nio.file.Path

object CommandRuntimeHelper {

    private val DEFAULT_WINDOWS_EXECUTABLE_EXTENSIONS = listOf(".com", ".exe", ".bat", ".cmd")
    private val WINDOWS_BATCH_EXTENSIONS = listOf(".bat", ".cmd")

    /**
     * Resolves a command name to an absolute executable path.
     *
     * On Windows this honors PATHEXT so that shims such as `npx.cmd` are found even though the PATH
     * directory does not contain an extensionless `npx` entry.
     */
    fun resolveCommand(
        command: String,
        extraEnvironment: Map<String, String> = emptyMap()
    ): String? {
        val commandFile = File(command)
        val isWindows = SystemInfo.isWindows

        if (commandFile.isAbsolute) {
            if (commandFile.exists() && commandFile.canExecute()) {
                return commandFile.absolutePath
            }
            return if (isWindows) {
                resolveWindowsExecutable(command, emptyList(), windowsExecutableExtensions())
            } else {
                null
            }
        }

        val environment = createEnvironment(
            extraEnvironment = extraEnvironment,
            resolvedCommand = null,
            includeResolvedCommandParent = false
        )
        val pathValue = environmentValue(environment, "PATH")

        return if (isWindows) {
            val directories = pathValue
                ?.takeIf { it.isNotBlank() }
                ?.let { PathEnvironmentVariableUtil.getPathDirs(it) }
                .orEmpty()
            resolveWindowsExecutable(command, directories, windowsExecutableExtensions())
        } else {
            if (pathValue.isNullOrBlank()) {
                PathEnvironmentVariableUtil.findInPath(command)?.absolutePath
            } else {
                PathEnvironmentVariableUtil.findInPath(command, pathValue, null)?.absolutePath
                    ?: PathEnvironmentVariableUtil.findInPath(command)?.absolutePath
            }
        }
    }

    fun createEnvironment(
        extraEnvironment: Map<String, String>,
        resolvedCommand: String? = null,
        includeResolvedCommandParent: Boolean = true
    ): MutableMap<String, String> {
        val parentEnvironment = EnvironmentUtil.getEnvironmentMap().ifEmpty { System.getenv() }
        val environment = parentEnvironment.toMutableMap()
        environment.putAll(extraEnvironment)
        EnvironmentUtil.inlineParentOccurrences(environment, parentEnvironment)

        if (includeResolvedCommandParent) {
            resolvedCommand
                ?.let(::File)
                ?.parentFile
                ?.takeIf { it.isDirectory }
                ?.absolutePath
                ?.let { appendPathEntry(environment, it) }
        }

        return environment
    }

    /**
     * Builds the command that should be passed to the process API.
     *
     * Windows cannot execute `.cmd`/`.bat` files directly, so batch scripts are launched through
     * `cmd.exe /d /s /c`. Other platforms keep the original command line, which preserves BSD/sh
     * behaviour.
     */
    fun buildProcessCommand(
        command: String,
        args: List<String>,
        isWindows: Boolean = SystemInfo.isWindows
    ): ProcessCommand {
        if (!isWindows || !isWindowsBatchScript(command)) {
            return ProcessCommand(executable = command, arguments = args)
        }

        val scriptArguments = buildList {
            add("/d")
            add("/s")
            add("/c")
            add(buildWindowsBatchCommandLine(command, args))
        }
        return ProcessCommand(
            executable = windowsCommandInterpreter(),
            arguments = scriptArguments,
            requiresWindowsShell = true
        )
    }

    fun startProcess(
        command: ProcessCommand,
        cwd: Path,
        env: Map<String, String>,
        redirectErrorStream: Boolean
    ): Process {
        if (!command.requiresWindowsShell) {
            return GeneralCommandLine().apply {
                withExePath(command.executable)
                withParameters(command.arguments)
                withWorkDirectory(cwd.toFile())
                withEnvironment(env)
                withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
                withRedirectErrorStream(redirectErrorStream)
            }.createProcess()
        }

        return ProcessBuilder(buildList {
            add(command.executable)
            addAll(command.arguments)
        }).apply {
            directory(cwd.toFile())
            redirectErrorStream(redirectErrorStream)
            environment().clear()
            environment().putAll(env)
        }.start()
    }

    internal fun resolveWindowsExecutable(
        command: String,
        pathDirectories: List<String>,
        executableExtensions: List<String>
    ): String? {
        val extensions = executableExtensions
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val hasKnownExtension = extensions.any { command.endsWith(it, ignoreCase = true) }
        val names = if (hasKnownExtension) {
            listOf(command)
        } else {
            // Windows does not execute extensionless files directly, so PATHEXT matches take priority.
            // This avoids picking the shell-script `npx` shim that ships next to `npx.cmd`.
            extensions.map { command + it }
        }

        val commandFile = File(command)
        val candidates = if (commandFile.isAbsolute) {
            names.asSequence().map { File(it) }
        } else {
            pathDirectories.asSequence().flatMap { directory ->
                names.asSequence().map { File(directory, it) }
            }
        }

        return candidates
            .firstOrNull { it.isFile && it.canExecute() }
            ?.absolutePath
    }

    internal fun buildWindowsBatchCommandLine(command: String, args: List<String>): String {
        val builder = StringBuilder()
        builder.append('"').append(command).append('"')
        args.forEach { argument ->
            builder.append(' ').append(quoteWindowsBatchArgument(argument))
        }
        // Outer quotes make cmd.exe strip exactly them, keeping the quoted script path intact.
        return "\"" + builder + "\""
    }

    private fun quoteWindowsBatchArgument(argument: String): String {
        if (argument.isEmpty()) {
            return "\"\""
        }
        val needsQuotes = argument.any { it.isWhitespace() || it in WINDOWS_BATCH_SHELL_SPECIAL_CHARS }
        if (!needsQuotes) {
            return argument
        }
        return "\"" + argument.replace("\"", "\\\"") + "\""
    }

    private fun isWindowsBatchScript(command: String): Boolean {
        return WINDOWS_BATCH_EXTENSIONS.any { command.endsWith(it, ignoreCase = true) }
    }

    private fun windowsCommandInterpreter(): String {
        return System.getenv("ComSpec")
            ?.takeIf { it.isNotBlank() }
            ?: "cmd.exe"
    }

    private fun windowsExecutableExtensions(): List<String> {
        return PathEnvironmentVariableUtil.getWindowsExecutableFileExtensions()
            .ifEmpty { DEFAULT_WINDOWS_EXECUTABLE_EXTENSIONS }
    }

    private fun environmentValue(environment: Map<String, String>, key: String): String? {
        return environment[key]
            ?: environment.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
    }

    private fun appendPathEntry(
        environment: MutableMap<String, String>,
        pathEntry: String
    ) {
        val pathEntries = linkedSetOf<String>()
        val currentPath = environmentValue(environment, "PATH")
        if (!currentPath.isNullOrBlank()) {
            PathEnvironmentVariableUtil.getPathDirs(currentPath).forEach(pathEntries::add)
        }
        pathEntries.add(pathEntry)
        environment["PATH"] = pathEntries.joinToString(File.pathSeparator)
    }

    private const val WINDOWS_BATCH_SHELL_SPECIAL_CHARS = "&|<>^()\"%!"
}

data class ProcessCommand(
    val executable: String,
    val arguments: List<String>,
    val requiresWindowsShell: Boolean = false
)
