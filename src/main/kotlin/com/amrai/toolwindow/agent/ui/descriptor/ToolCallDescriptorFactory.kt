package com.amrai.toolwindow.agent.ui.descriptor

import com.intellij.icons.AllIcons
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import com.amrai.Icons
import com.amrai.agent.ToolName
import com.amrai.agent.external.events.AcpBashPreviewArgs
import com.amrai.agent.external.events.AcpSearchPreviewArgs
import com.amrai.agent.external.events.AcpToolCallArgs
import com.amrai.agent.tools.*
import com.amrai.agent.tools.ide.*
import com.amrai.diagnostics.DiagnosticsFilter
import com.amrai.toolwindow.agent.ui.AgentUiConfig
import com.amrai.toolwindow.agent.ui.approval.DiffViewAction
import com.amrai.toolwindow.agent.ui.renderer.ChangeColors
import com.amrai.toolwindow.agent.ui.renderer.DiffBadgeText
import com.amrai.toolwindow.agent.ui.renderer.diffBadgeText
import com.amrai.toolwindow.agent.ui.renderer.lineDiffStats
import com.amrai.ui.UIUtil
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*
import kotlin.math.absoluteValue

object ToolCallDescriptorFactory {

    private const val DEFAULT_TASK_LIST_LABEL = "Updated task list"

    private val logger = thisLogger()

    fun create(
        project: Project,
        toolName: String,
        args: Any,
        result: Any? = null,
        overrideKind: ToolKind? = null,
        summary: String? = null,
        fileChangeSnapshot: FileChangeSnapshot? = null
    ): ToolCallDescriptor {
        val name = ToolName.fromString(toolName)
        val kind = overrideKind ?: detectToolKind(name, args, result)
        if (kind == ToolKind.OTHER) {
            logger.warn("Unrecognized tool descriptor toolName=$toolName}")
        }

        val projectId = project.locationHash
        return when (kind) {
            ToolKind.SEARCH -> createSearchDescriptor(args, result, projectId)
            ToolKind.READ -> createReadDescriptor(args, result, projectId)
            ToolKind.WRITE -> createWriteDescriptor(
                project,
                args,
                result,
                projectId,
                fileChangeSnapshot
            )

            ToolKind.EDIT -> createEditDescriptor(
                project,
                args,
                result,
                projectId,
                fileChangeSnapshot
            )

            ToolKind.BASH,
            ToolKind.BASH_OUTPUT,
            ToolKind.KILL_SHELL -> createBashDescriptor(args, result, projectId)

            ToolKind.WEB -> createWebDescriptor(args, result, projectId)
            ToolKind.TASK -> createTaskDescriptor(args, result, projectId, summary)
            ToolKind.TODO_WRITE -> createTodoWriteDescriptor(args, result, projectId)
            ToolKind.MCP -> createMcpDescriptor(toolName, args, result, projectId)

            ToolKind.LIBRARY_RESOLVE -> createLibraryResolveDescriptor(args, result, projectId)
            ToolKind.LIBRARY_DOCS -> createLibraryDocsDescriptor(args, result, projectId)
            ToolKind.SKILL -> createSkillDescriptor(args, result, projectId)
            ToolKind.ASK_QUESTION -> createAskDescriptor(args, result, projectId)
            ToolKind.EXIT -> createExitDescriptor(args, result, projectId)
            ToolKind.DIAGNOSTICS -> createDiagnosticsDescriptor(args, result, projectId)
            ToolKind.IDE_RUN_CONFIGURATIONS ->
                IdeToolDescriptors.createRunConfigurationDescriptor(args, result, projectId)

            ToolKind.IDE_EXECUTE_RUN_CONFIGURATION ->
                IdeToolDescriptors.createExecuteRunConfigurationDescriptor(args, result, projectId)

            ToolKind.IDE_BREAKPOINT ->
                IdeToolDescriptors.createBreakpointDescriptor(args, result, projectId)

            ToolKind.IDE_BREAKPOINTS ->
                IdeToolDescriptors.createGetBreakpointsDescriptor(args, result, projectId)

            ToolKind.IDE_DEBUG_SESSIONS ->
                IdeToolDescriptors.createDebugSessionsDescriptor(args, result, projectId)

            ToolKind.IDE_RUN_OUTPUT ->
                IdeToolDescriptors.createRunOutputDescriptor(args, result, projectId)

            ToolKind.IDE_DEBUG_SESSION_CONTROL ->
                IdeToolDescriptors.createDebugSessionControlDescriptor(args, result, projectId)

            ToolKind.OTHER -> createOtherDescriptor(toolName, args, result, projectId)
        }
    }

    private fun detectToolKind(toolName: ToolName?, args: Any, result: Any?): ToolKind {
        return when {
            toolName == ToolName.INTELLIJ_SEARCH || args is IntelliJSearchTool.Args || args is AcpSearchPreviewArgs -> ToolKind.SEARCH
            toolName == ToolName.EDIT || args is EditTool.Args || args is AcpToolCallArgs.Edit || result is EditTool.Result || extractEditArgs(args) != null -> ToolKind.EDIT
            toolName == ToolName.WRITE || args is WriteTool.Args || args is AcpToolCallArgs.Write || result is WriteTool.Result || extractWriteArgs(args) != null -> ToolKind.WRITE
            toolName == ToolName.READ || args is ReadTool.Args || args is AcpToolCallArgs.Read || result is ReadTool.Result || extractReadArgs(args) != null -> ToolKind.READ
            toolName == ToolName.BASH || args is BashTool.Args || args is AcpBashPreviewArgs -> ToolKind.BASH
            toolName == ToolName.BASH_OUTPUT || args is BashOutputTool.Args -> ToolKind.BASH_OUTPUT
            toolName == ToolName.KILL_SHELL || args is KillShellTool.Args -> ToolKind.KILL_SHELL
            toolName == ToolName.WEB_SEARCH || args is WebSearchTool.Args || result is WebSearchTool.Result -> ToolKind.WEB
            toolName == ToolName.WEB_FETCH || args is WebFetchTool.Args || result is WebFetchTool.Result -> ToolKind.WEB
            looksLikeWebPayload(args) -> ToolKind.WEB
            toolName == ToolName.TASK || args is TaskTool.Args -> ToolKind.TASK
            toolName == ToolName.TODO_WRITE || args is TodoWriteTool.Args -> ToolKind.TODO_WRITE
            toolName == ToolName.MCP || args is McpTool.Args || result is McpTool.Result -> ToolKind.MCP
            toolName == ToolName.RESOLVE_LIBRARY_ID || args is ResolveLibraryIdTool.Args -> ToolKind.LIBRARY_RESOLVE
            toolName == ToolName.GET_LIBRARY_DOCS || args is GetLibraryDocsTool.Args -> ToolKind.LIBRARY_DOCS
            toolName == ToolName.LOAD_SKILL || args is LoadSkillTool.Args -> ToolKind.SKILL
            toolName == ToolName.ASK_USER_QUESTION || args is AskUserQuestionTool.Args -> ToolKind.ASK_QUESTION
            toolName == ToolName.EXIT -> ToolKind.EXIT
            toolName == ToolName.DIAGNOSTICS || args is DiagnosticsTool.Args -> ToolKind.DIAGNOSTICS
            toolName == ToolName.GET_RUN_CONFIGURATIONS ||
                    args is GetRunConfigurationsTool.Args -> ToolKind.IDE_RUN_CONFIGURATIONS

            toolName == ToolName.EXECUTE_RUN_CONFIGURATION ||
                    args is ExecuteRunConfigurationTool.Args -> ToolKind.IDE_EXECUTE_RUN_CONFIGURATION

            toolName == ToolName.BREAKPOINT || args is BreakpointTool.Args -> ToolKind.IDE_BREAKPOINT
            toolName == ToolName.GET_BREAKPOINTS || args is GetBreakpointsTool.Args -> ToolKind.IDE_BREAKPOINTS
            toolName == ToolName.GET_DEBUG_SESSIONS || args is GetDebugSessionsTool.Args -> ToolKind.IDE_DEBUG_SESSIONS
            toolName == ToolName.GET_RUN_OUTPUT || args is GetRunOutputTool.Args -> ToolKind.IDE_RUN_OUTPUT
            toolName == ToolName.DEBUG_SESSION_CONTROL ||
                    args is DebugSessionControlTool.Args -> ToolKind.IDE_DEBUG_SESSION_CONTROL

            else -> ToolKind.OTHER
        }
    }

    private fun createMcpDescriptor(
        toolName: String,
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val mcpArgs = args as? McpTool.Args
        val mcpResult = result as? McpTool.Result
        val resolvedToolName = mcpResult?.toolName ?: mcpArgs?.toolName ?: toolName
        val server =
            mcpResult?.serverName ?: mcpResult?.serverId ?: mcpArgs?.serverName ?: mcpArgs?.serverId
        val summary = mcpArgs?.arguments
            ?.entries
            ?.take(2)
            ?.joinToString(" · ") { (key, value) ->
                val valueText = value.toString().trim('"')
                "$key=${truncateQuery(valueText)}"
            }

        val actions = if (mcpResult != null) {
            listOf(
                ToolAction("Output", AllIcons.Actions.Show) {
                    showTextDialog(mcpResult.output, "MCP Tool Output: ${mcpResult.toolName}")
                }
            )
        } else {
            emptyList()
        }
        val serverBadge = server?.takeIf { it.isNotBlank() }?.let { Badge(it) }

        return ToolCallDescriptor(
            kind = ToolKind.MCP,
            icon = Icons.MCP,
            titlePrefix = "MCP:",
            titleMain = resolvedToolName,
            tooltip = "MCP tool call: $resolvedToolName",
            args = args,
            result = result,
            projectId = projectId,
            secondaryBadges = listOfNotNull(serverBadge),
            actions = actions,
            summary = summary
        )
    }

    private fun createSkillDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val skillName = (args as? LoadSkillTool.Args)?.skillName.orEmpty()
        val actions = when (result) {
            is LoadSkillTool.Result.Success -> listOf(
                ToolAction("Content", AllIcons.Actions.Show) {
                    showTextDialog(result.loadedContent, "Skill Content: ${result.name}")
                }
            )

            else -> emptyList()
        }
        return ToolCallDescriptor(
            kind = ToolKind.SKILL,
            icon = AllIcons.Nodes.Template,
            titlePrefix = "Skill:",
            titleMain = skillName,
            tooltip = "Load reusable project skill",
            args = args,
            result = result,
            projectId = projectId,
            actions = actions,
            detailText = if (result is LoadSkillTool.Result.Success) {
                "Loaded into context"
            } else {
                null
            }
        )
    }

    private fun createAskDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        return ToolCallDescriptor(
            kind = ToolKind.ASK_QUESTION,
            icon = AllIcons.General.ContextHelp,
            titlePrefix = "Clarify Requirements",
            titleMain = "",
            tooltip = "Ask the user clarifying questions",
            args = args,
            result = result,
            projectId = projectId
        )
    }

    private fun createExitDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        return ToolCallDescriptor(
            kind = ToolKind.EXIT,
            icon = AllIcons.Actions.Exit,
            titlePrefix = "Exit",
            titleMain = "",
            tooltip = "Agent task completed",
            args = args,
            result = result,
            projectId = projectId
        )
    }

    private fun createScrollPaneWithBorder(textArea: JTextArea): JScrollPane {
        return JScrollPane(textArea).apply {
            preferredSize = JBUI.size(700, 400)
            border = JBUI.Borders.customLine(
                JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()
            )
        }
    }

    private fun createFooterButtonPanel(vararg buttons: JButton): JPanel {
        return JPanel(FlowLayout(FlowLayout.RIGHT)).apply {
            isOpaque = false
            for (button in buttons) {
                add(button)
            }
        }
    }

    private fun createDialogFooterPanel(dialog: JDialog): JPanel {
        return createFooterButtonPanel(
            JButton("Close").apply { addActionListener { dialog.dispose() } }
        )
    }

    private fun createDialogFooterPanelWithCopy(dialog: JDialog, content: String): JPanel {
        return createFooterButtonPanel(
            JButton("Copy").apply {
                addActionListener {
                    val selection = StringSelection(content)
                    Toolkit.getDefaultToolkit().systemClipboard.setContents(
                        selection,
                        null
                    )
                }
            },
            JButton("Close").apply { addActionListener { dialog.dispose() } }
        )
    }

    private fun showDialog(dialog: JDialog, scrollPane: JScrollPane, footerPanel: JPanel) {
        dialog.contentPane = BorderLayoutPanel().apply {
            add(scrollPane, BorderLayout.CENTER)
            add(footerPanel, BorderLayout.SOUTH)
        }
        dialog.pack()
        dialog.setLocationRelativeTo(null)
        dialog.isVisible = true
    }

    fun showTextDialog(content: String, title: String) {
        val dialog = JDialog().apply {
            this.title = title
            isModal = true
        }
        val textArea = UIUtil.createReadOnlyTextArea(content)
        val scrollPane = createScrollPaneWithBorder(textArea)
        val footer = createDialogFooterPanelWithCopy(dialog, content)
        showDialog(dialog, scrollPane, footer)
    }

    private fun resolveFilePath(argPath: String?, resultPath: String?): String {
        return argPath?.takeUnless { it.isBlank() }
            ?: resultPath?.takeUnless { it.isBlank() }
            ?: ""
    }

    private fun extractRawFilePath(args: Any): String? {
        return when (args) {
            is JsonObject -> jsonObjectString(args, "file_path", "filePath", "path")
            is Map<*, *> -> mapString(args, "file_path", "filePath", "path")
            else -> null
        }
    }

    private fun createReadDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val readArgs = extractReadArgs(args)
        val argPath = readArgs?.filePath ?: extractRawFilePath(args)
        val resultPath = (result as? ReadTool.Result.Success)?.filePath
            ?: (result as? ReadTool.Result.Error)?.filePath
        val filePath = resolveFilePath(argPath, resultPath)
        val fileName = extractBaseName(filePath)
        val lineBadge = when (result) {
            is ReadTool.Result.Success -> Badge(
                "${result.lineCount} lines",
                JBColor.BLUE,
                action = { showTextDialog(result.content, "File Content: $fileName") }
            )

            else -> null
        }

        return ToolCallDescriptor(
            kind = ToolKind.READ,
            icon = AllIcons.FileTypes.Text,
            titlePrefix = "Read:",
            titleMain = "",
            tooltip = if (filePath.isNotBlank()) "Read file: $filePath" else "Read file",
            fileLink = FileLink(
                path = filePath,
                displayName = fileName,
                enabled = filePath.isNotBlank()
            ),
            secondaryBadges = listOfNotNull(lineBadge),
            args = args,
            result = result,
            projectId = projectId,
            detailText = null
        )
    }

    private fun createWriteDescriptor(
        project: Project,
        args: Any,
        result: Any?,
        projectId: String?,
        fileChangeSnapshot: FileChangeSnapshot?
    ): ToolCallDescriptor {
        val writeArgs = extractWriteArgs(args)
        val argPath = writeArgs?.filePath ?: extractRawFilePath(args)
        val resultPath = (result as? WriteTool.Result.Success)?.filePath
            ?: (result as? WriteTool.Result.Error)?.filePath
        val filePath = resolveFilePath(argPath, resultPath)
        val fileName = extractBaseName(filePath)

        val badges = mutableListOf<Badge>()
        val actions = mutableListOf<ToolAction>()
        var diffPreview: ToolCallDiffPreview? = null

        if (result is WriteTool.Result) {
            when (result) {
                is WriteTool.Result.Success -> {
                    badges.add(Badge("written", JBColor.GREEN))
                    if (fileChangeSnapshot != null) {
                        val (inserted, deleted, changed) = lineDiffStats(
                            fileChangeSnapshot.beforeText,
                            fileChangeSnapshot.afterText
                        )
                        badges.addAll(getDiffBadges(diffBadgeText(inserted, deleted, changed)))
                        if (filePath.isNotBlank()) {
                            diffPreview = ToolCallDiffPreview(filePath, fileChangeSnapshot)
                        }
                        actions.add(
                            ToolAction("View Diff", AllIcons.Actions.Diff) {
                                DiffViewAction.showDiff(
                                    fileChangeSnapshot.beforeText,
                                    fileChangeSnapshot.afterText,
                                    "Changes in $fileName",
                                    project
                                )
                            }
                        )
                    } else if (filePath.isNotBlank()) {
                        actions.add(
                            ToolAction("Changes", AllIcons.Actions.Diff) {
                                DiffViewAction.showDiff(filePath, project)
                            }
                        )
                    }
                }

                is WriteTool.Result.Error -> {
                    badges.add(Badge("Error", JBColor.RED))
                }
            }
        }

        return ToolCallDescriptor(
            kind = ToolKind.WRITE,
            icon = AllIcons.FileTypes.Text,
            titlePrefix = "Write:",
            titleMain = "",
            tooltip = if (filePath.isNotBlank()) "Write file: $filePath" else "Write file",
            secondaryBadges = badges,
            fileLink = FileLink(
                path = filePath,
                displayName = fileName,
                enabled = result != null && filePath.isNotBlank()
            ),
            actions = actions,
            args = args,
            result = result,
            projectId = projectId,
            detailText = when (result) {
                is WriteTool.Result.Success -> {
                    if (writeArgs != null && writeArgs.content.isNotEmpty()) {
                        "${writeArgs.content.lines().size} lines written"
                    } else if (result.bytesWritten > 0) {
                        "${result.bytesWritten} bytes written"
                    } else {
                        "File written"
                    }
                }
                is WriteTool.Result.Error -> "Write failed"
                else -> null
            },
            diffPreview = diffPreview
        )
    }

    private fun createEditDescriptor(
        project: Project,
        args: Any,
        result: Any?,
        projectId: String?,
        fileChangeSnapshot: FileChangeSnapshot?
    ): ToolCallDescriptor {
        val editArgs = extractEditArgs(args)
        val argPath = editArgs?.filePath ?: extractRawFilePath(args)
        val resultPath = (result as? EditTool.Result.Success)?.filePath
            ?: (result as? EditTool.Result.Error)?.filePath
        val filePath = resolveFilePath(argPath, resultPath)
        val displayName = extractBaseName(filePath)
        val badges = mutableListOf<Badge>()
        val actions = mutableListOf<ToolAction>()
        var diffPreview: ToolCallDiffPreview? = null
        when (result) {
            is EditTool.Result.Success -> {
                val stats = computeEditDiffStats(fileChangeSnapshot, editArgs, result)
                badges.addAll(getDiffBadges(diffBadgeText(stats.first, stats.second, stats.third)))
                actions.add(
                    createEditDiffAction(
                        project,
                        fileChangeSnapshot,
                        editArgs,
                        result,
                        filePath,
                        displayName
                    )
                )
                if (fileChangeSnapshot != null && filePath.isNotBlank()) {
                    diffPreview = ToolCallDiffPreview(filePath, fileChangeSnapshot)
                }
            }

            is EditTool.Result.Error -> {
                badges.add(Badge("Error", JBColor.RED))
            }
        }

        val editLocations = when (result) {
            is EditTool.Result.Success -> result.editLocations
            else -> emptyList()
        }

        val firstLocation = editLocations.firstOrNull()
        return ToolCallDescriptor(
            kind = ToolKind.EDIT,
            icon = AllIcons.Actions.Edit,
            titlePrefix = "Edit:",
            titleMain = "",
            subtitleText = editArgs?.shortDescription?.trim()?.takeIf { it.isNotEmpty() },
            tooltip = if (filePath.isNotBlank()) "Edit file: $filePath" else "Edit file",
            secondaryBadges = badges,
            fileLink = FileLink(
                path = filePath,
                displayName = displayName,
                enabled = filePath.isNotBlank(),
                line = firstLocation?.line,
                column = firstLocation?.column
            ),
            actions = actions,
            args = args,
            result = result,
            projectId = projectId,
            detailText = when (result) {
                is EditTool.Result.Success -> "${result.replacementsMade} replacement${if (result.replacementsMade == 1) "" else "s"} applied"
                is EditTool.Result.Error -> "Edit failed"
                else -> null
            },
            diffPreview = diffPreview
        )
    }

    private fun computeEditDiffStats(
        fileChangeSnapshot: FileChangeSnapshot?,
        editArgs: EditTool.Args?,
        result: EditTool.Result.Success
    ): Triple<Int, Int, Int> {
        if (fileChangeSnapshot != null) {
            return lineDiffStats(fileChangeSnapshot.beforeText, fileChangeSnapshot.afterText)
        }
        if (editArgs == null) {
            return Triple(0, 0, 0)
        }
        val oldLines = editArgs.oldString.split('\n').size
        val newLines = editArgs.newString.split('\n').size
        val changedPer = minOf(oldLines, newLines)
        val addedPer = (newLines - oldLines).coerceAtLeast(0)
        val deletedPer = (oldLines - newLines).coerceAtLeast(0)
        return Triple(
            addedPer * result.replacementsMade,
            deletedPer * result.replacementsMade,
            changedPer * result.replacementsMade
        )
    }

    private fun createEditDiffAction(
        project: Project,
        fileChangeSnapshot: FileChangeSnapshot?,
        editArgs: EditTool.Args?,
        result: EditTool.Result.Success,
        filePath: String,
        displayName: String
    ): ToolAction {
        return ToolAction("View Diff", AllIcons.Actions.Diff) { _ ->
            when {
                fileChangeSnapshot != null -> {
                    DiffViewAction.showDiff(
                        fileChangeSnapshot.beforeText,
                        fileChangeSnapshot.afterText,
                        "Changes in $displayName",
                        project
                    )
                }

                editArgs != null -> {
                    try {
                        val path = Path.of(editArgs.filePath)
                        val after = Files.readString(path)
                        val before = if (editArgs.replaceAll) {
                            after.replace(editArgs.newString, editArgs.oldString)
                        } else {
                            replaceFirstNOccurrences(
                                after,
                                editArgs.newString,
                                editArgs.oldString,
                                result.replacementsMade
                            )
                        }
                        DiffViewAction.showDiff(
                            before,
                            after,
                            "Changes in $displayName",
                            project
                        )
                    } catch (_: Exception) {
                        DiffViewAction.showDiff(editArgs.filePath, project)
                    }
                }

                filePath.isNotBlank() -> {
                    DiffViewAction.showDiff(filePath, project)
                }
            }
        }
    }

    private fun extractEditArgs(args: Any): EditTool.Args? {
        return when (args) {
            is EditTool.Args -> args
            is AcpToolCallArgs.Edit -> args.value
            is JsonObject -> {
                val path = jsonObjectString(args, "file_path", "filePath", "path") ?: return null
                val oldString = jsonObjectString(args, "old_string", "oldString")
                val newString = jsonObjectString(args, "new_string", "newString")
                val desc = jsonObjectString(args, "short_description", "shortDescription", "description")
                val replaceAll = jsonObjectReplaceAll(args) ?: false
                if (oldString == null && newString == null && desc == null) return null
                EditTool.Args(
                    filePath = path,
                    oldString = oldString.orEmpty(),
                    newString = newString.orEmpty(),
                    shortDescription = desc.orEmpty(),
                    replaceAll = replaceAll
                )
            }
            is Map<*, *> -> {
                val path = mapString(args, "file_path", "filePath", "path") ?: return null
                val oldString = mapString(args, "old_string", "oldString")
                val newString = mapString(args, "new_string", "newString")
                val desc = mapString(args, "short_description", "shortDescription", "description")
                val replaceAll = mapReplaceAll(args) ?: false
                if (oldString == null && newString == null && desc == null) return null
                EditTool.Args(
                    filePath = path,
                    oldString = oldString.orEmpty(),
                    newString = newString.orEmpty(),
                    shortDescription = desc.orEmpty(),
                    replaceAll = replaceAll
                )
            }
            else -> null
        }
    }

    private fun extractWriteArgs(args: Any): WriteTool.Args? {
        return when (args) {
            is WriteTool.Args -> args
            is AcpToolCallArgs.Write -> args.value
            is JsonObject -> {
                val path = jsonObjectString(args, "file_path", "filePath", "path") ?: return null
                if (!jsonObjectHasKey(args, "content", "text")) return null
                val content = jsonObjectString(args, "content", "text").orEmpty()
                WriteTool.Args(filePath = path, content = content)
            }
            is Map<*, *> -> {
                val path = mapString(args, "file_path", "filePath", "path") ?: return null
                if (!mapHasKey(args, "content", "text")) return null
                val content = mapString(args, "content", "text").orEmpty()
                WriteTool.Args(filePath = path, content = content)
            }
            else -> null
        }
    }

    private fun extractReadArgs(args: Any): ReadTool.Args? {
        return when (args) {
            is ReadTool.Args -> args
            is AcpToolCallArgs.Read -> args.value
            is JsonObject -> {
                val path = jsonObjectString(args, "file_path", "filePath", "path") ?: return null
                val offset = (args["offset"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                    ?: (args["line"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                val limit = (args["limit"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                ReadTool.Args(filePath = path, offset = offset, limit = limit)
            }
            is Map<*, *> -> {
                val path = mapString(args, "file_path", "filePath", "path") ?: return null
                val offset = (args["offset"] as? Number)?.toInt() ?: (args["line"] as? Number)?.toInt()
                val limit = (args["limit"] as? Number)?.toInt()
                ReadTool.Args(filePath = path, offset = offset, limit = limit)
            }
            else -> null
        }
    }

    private fun getDiffBadges(texts: DiffBadgeText): List<Badge> {
        return listOfNotNull(
            texts.inserted.takeIf(::hasNonZeroDiffCount)?.let { Badge(it, ChangeColors.inserted) },
            texts.deleted.takeIf(::hasNonZeroDiffCount)?.let { Badge(it, ChangeColors.deleted) },
            texts.changed.takeIf(::hasNonZeroDiffCount)?.let { Badge(it, ChangeColors.modified) }
        )
    }

    private fun hasNonZeroDiffCount(text: String): Boolean {
        val count = text
            .drop(1)
            .trim()
            .takeWhile { it.isDigit() }
            .toIntOrNull()
        return count != null && count > 0
    }

    private fun replaceFirstNOccurrences(
        input: String,
        target: String,
        replacement: String,
        n: Int
    ): String {
        if (n <= 0 || target.isEmpty()) return input
        var remaining = n
        var idx: Int
        val sb = StringBuilder()
        var cursor = 0
        while (remaining > 0) {
            idx = input.indexOf(target, cursor)
            if (idx < 0) break
            sb.append(input, cursor, idx)
            sb.append(replacement)
            cursor = idx + target.length
            remaining--
        }
        sb.append(input.substring(cursor))
        return sb.toString()
    }

    private fun createBashDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val command = when (args) {
            is BashTool.Args -> args.command
            is AcpBashPreviewArgs -> args.command ?: args.title
            is BashOutputTool.Args -> args.bashId
            is KillShellTool.Args -> "kill_shell"
            else -> null
        }
        val isGenericBashPreview = args is AcpBashPreviewArgs &&
                args.command == null &&
                args.title.equals("Run shell command", ignoreCase = true)
        val titleMain = if (command == null || isGenericBashPreview)
            "Pending command" else truncateCommand(command)
        val tooltip = if (isGenericBashPreview) "Command pending approval" else "Command: $command"

        return ToolCallDescriptor(
            kind = ToolKind.BASH,
            icon = AllIcons.Nodes.Console,
            titlePrefix = "Bash:",
            titleMain = titleMain,
            tooltip = tooltip,
            supportsStreaming = true,
            args = args,
            result = result,
            projectId = projectId,
            secondaryLayout = ToolCallSecondaryLayout.STACKED
        )
    }

    private fun createSearchDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val searchArgs = args as? IntelliJSearchTool.Args
        val searchPreviewArgs = args as? AcpSearchPreviewArgs
        val pattern = searchArgs?.pattern ?: searchPreviewArgs?.pattern.orEmpty()
        val scopeOrPath = searchArgs?.path?.substringAfterLast('/')
            ?: searchPreviewArgs?.path?.substringAfterLast('/')
            ?: (searchArgs?.scope ?: "")
        val titleMain = if (pattern.isBlank()) {
            scopeOrPath.ifBlank {
                searchPreviewArgs?.title?.takeIf {
                    it.isNotBlank() && !it.equals("search", ignoreCase = true)
                } ?: "Pending query"
            }
        } else {
            buildSearchDisplay(truncatePattern(pattern), scopeOrPath)
        }

        return ToolCallDescriptor(
            kind = ToolKind.SEARCH,
            icon = AllIcons.Actions.Search,
            titlePrefix = "Search:",
            titleMain = titleMain,
            tooltip = if (pattern.isBlank()) {
                searchPreviewArgs?.path?.let { "Search in $it" }
                    ?: searchPreviewArgs?.title?.takeIf {
                        it.isNotBlank() && !it.equals(
                            "search",
                            ignoreCase = true
                        )
                    }
                    ?: "Search query pending"
            } else if (scopeOrPath.isBlank()) {
                "Search: \"$pattern\""
            } else {
                "Search: \"$pattern\" in $scopeOrPath"
            },
            args = args,
            result = result,
            projectId = projectId,
            detailText = (result as? IntelliJSearchTool.Result)?.let {
                if (it.totalMatches == 0) "No matches found" else "${it.totalMatches} result${if (it.totalMatches == 1) "" else "s"}"
            }
        )
    }

    private fun createWebDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val isFetch = isWebFetchArgs(args) || result is WebFetchTool.Result
        val query = extractWebQuery(args, result)

        val titlePrefix = if (isFetch) "Fetch:" else "Web:"

        val tooltip = if (isFetch) "Fetch: $query" else "Web search: $query"

        val truncatedQuery = truncateQuery(query)

        return ToolCallDescriptor(
            kind = ToolKind.WEB,
            icon = AllIcons.General.Web,
            titlePrefix = titlePrefix,
            titleMain = truncatedQuery,
            tooltip = tooltip,
            secondaryBadges = buildWebBadges(args, result),
            actions = buildWebActions(result),
            args = args,
            result = result,
            projectId = projectId,
            detailText = when (result) {
                is WebSearchTool.Result -> "${result.results.size} result${if (result.results.size == 1) "" else "s"}"
                is WebFetchTool.Result -> result.statusCode?.let { "HTTP $it" } ?: result.finalUrl
                ?: result.url

                else -> null
            }
        )
    }

    private fun extractWebQuery(args: Any, result: Any?): String {
        return when (args) {
            is WebSearchTool.Args -> args.query
            is WebFetchTool.Args -> args.url
            is String -> extractFirstUrl(args) ?: args.ifBlank { "Unknown" }
            is JsonObject -> jsonObjectString(args, "url", "uri", "href", "link", "query", "q")
                ?: extractFirstUrl(args.toString())
                ?: "Unknown"

            is Map<*, *> -> mapString(args, "url", "uri", "href", "link", "query", "q")
                ?: extractFirstUrl(args.toString())
                ?: "Unknown"

            else -> (result as? WebFetchTool.Result)?.url ?: "Unknown"
        }
    }

    private fun isWebFetchArgs(args: Any): Boolean {
        return when (args) {
            is WebFetchTool.Args -> true
            is JsonObject -> jsonObjectString(args, "url", "uri", "href", "link") != null
            is Map<*, *> -> mapString(args, "url", "uri", "href", "link") != null
            is String -> extractFirstUrl(args) != null
            else -> false
        }
    }

    private fun looksLikeWebPayload(args: Any): Boolean {
        return when (args) {
            is JsonObject -> jsonObjectString(
                args,
                "url",
                "uri",
                "href",
                "link",
                "query",
                "q"
            ) != null

            is Map<*, *> -> mapString(args, "url", "uri", "href", "link", "query", "q") != null
            is String -> extractFirstUrl(args) != null
            else -> false
        }
    }

    private fun jsonObjectString(obj: JsonObject, vararg keys: String): String? {
        return keys.firstNotNullOfOrNull { key ->
            (obj[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        } ?: (obj["action"] as? JsonObject)?.let { action ->
            keys.firstNotNullOfOrNull { key ->
                (action[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        }
    }

    private fun mapString(map: Map<*, *>, vararg keys: String): String? {
        return keys.firstNotNullOfOrNull { key ->
            (map[key] as? String)?.takeIf { it.isNotBlank() }
        } ?: (map["action"] as? Map<*, *>)?.let { action ->
            keys.firstNotNullOfOrNull { key ->
                (action[key] as? String)?.takeIf { it.isNotBlank() }
            }
        }
    }

    private fun jsonObjectReplaceAll(obj: JsonObject): Boolean? {
        val direct = (obj["replace_all"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
            ?: (obj["replaceAll"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
        if (direct != null) return direct
        val action = obj["action"] as? JsonObject ?: return null
        return (action["replace_all"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
            ?: (action["replaceAll"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
    }

    private fun mapReplaceAll(map: Map<*, *>): Boolean? {
        val direct = parseBoolean(map["replace_all"]) ?: parseBoolean(map["replaceAll"])
        if (direct != null) return direct
        val action = map["action"] as? Map<*, *> ?: return null
        return parseBoolean(action["replace_all"]) ?: parseBoolean(action["replaceAll"])
    }

    private fun parseBoolean(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is String -> value.toBooleanStrictOrNull()
        else -> null
    }

    private fun jsonObjectHasKey(obj: JsonObject, vararg keys: String): Boolean {
        return keys.any { it in obj } || (obj["action"] as? JsonObject)?.let { action ->
            keys.any { it in action }
        } == true
    }

    private fun mapHasKey(map: Map<*, *>, vararg keys: String): Boolean {
        return keys.any { it in map } || (map["action"] as? Map<*, *>)?.let { action ->
            keys.any { it in action }
        } == true
    }

    private fun createTaskDescriptor(
        args: Any,
        result: Any?,
        projectId: String?,
        summary: String? = null
    ): ToolCallDescriptor {
        val description = when (args) {
            is TaskTool.Args -> args.description
            else -> "Unknown"
        }

        val titlePrefix: String
        val prefixColor: JBColor?

        if (args is TaskTool.Args) {
            val subagentType = args.subagentType
            titlePrefix = "$subagentType:"
            prefixColor = getSubagentColor(subagentType)
        } else {
            titlePrefix = "Task:"
            prefixColor = null
        }

        val taskSummary = when {
            summary != null -> summary
            result is TaskTool.Result -> formatTaskSummary(result)
            else -> null
        }

        val actions = when (result) {
            is TaskTool.Result -> listOf(
                ToolAction("Output", AllIcons.Actions.Show) {
                    showTextDialog(result.output, "Subagent Output: ${result.description}")
                }
            )

            else -> emptyList()
        }

        return ToolCallDescriptor(
            kind = ToolKind.TASK,
            icon = AllIcons.Actions.Execute,
            titlePrefix = titlePrefix,
            titleMain = description,
            tooltip = "Task: $description",
            args = args,
            result = result,
            projectId = projectId,
            prefixColor = prefixColor,
            summary = taskSummary,
            actions = actions,
            secondaryLayout = ToolCallSecondaryLayout.STACKED
        )
    }

    private fun createTodoWriteDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val description = when (args) {
            is TodoWriteTool.Args -> todoWriteLabel(args)
            is JsonObject -> extractTodoWriteLabel(args) ?: DEFAULT_TASK_LIST_LABEL
            else -> DEFAULT_TASK_LIST_LABEL
        }
        val summary = when (args) {
            is TodoWriteTool.Args -> todoWriteSummary(args)
            is JsonObject -> extractTodoWriteSummary(args)
            else -> null
        }

        return ToolCallDescriptor(
            kind = ToolKind.TODO_WRITE,
            icon = AllIcons.Actions.Checked,
            titlePrefix = "Tasks:",
            titleMain = description,
            tooltip = "Update the session task list",
            args = args,
            result = result,
            projectId = projectId,
            summary = summary
        )
    }

    private fun formatTaskSummary(result: TaskTool.Result): String? {
        val parts = mutableListOf<String>()
        if (result.totalTokens > 0) {
            parts.add("${formatTokens(result.totalTokens)} tokens")
        }
        return if (parts.isNotEmpty()) parts.joinToString(" · ") else null
    }

    private fun formatTokens(tokens: Long): String {
        return if (tokens >= 1000) {
            "${tokens / 1000}K"
        } else {
            tokens.toString()
        }
    }

    private fun getSubagentColor(subagentType: String): JBColor {
        val hue = subagentType.hashCode().absoluteValue % 360
        val hueNormalized = hue.toFloat() / 360f

        val lightRgb = hslToRgb(hueNormalized, 0.75f, 0.45f)
        val lightColor = Color(lightRgb[0], lightRgb[1], lightRgb[2])

        val darkRgb = hslToRgb(hueNormalized, 0.70f, 0.70f)
        val darkColor = Color(darkRgb[0], darkRgb[1], darkRgb[2])

        return JBColor(lightColor, darkColor)
    }

    private fun hslToRgb(h: Float, s: Float, l: Float): IntArray {
        val r: Float
        val g: Float
        val b: Float

        if (s == 0f) {
            r = l
            g = l
            b = l
        } else {
            val q = if (l < 0.5f) l * (1 + s) else l + s - l * s
            val p = 2 * l - q
            r = hueToRgb(p, q, h + 1f / 3f)
            g = hueToRgb(p, q, h)
            b = hueToRgb(p, q, h - 1f / 3f)
        }

        return intArrayOf((r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
    }

    private fun hueToRgb(p: Float, q: Float, t: Float): Float {
        var t = t
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        if (t < 1f / 6f) return p + (q - p) * 6 * t
        if (t < 1f / 2f) return q
        if (t < 2f / 3f) return p + (q - p) * (2f / 3f - t) * 6f
        return p
    }

    private fun todoWriteLabel(args: TodoWriteTool.Args): String {
        val inProgress =
            args.todos.firstOrNull { it.status == TodoWriteTool.TodoStatus.IN_PROGRESS }
        if (inProgress != null && inProgress.activeForm.isNotBlank()) {
            return inProgress.activeForm
        }
        val completed = args.todos.firstOrNull { it.status == TodoWriteTool.TodoStatus.COMPLETED }
        if (completed != null && completed.content.isNotBlank()) {
            return "Marked task done: ${completed.content}"
        }
        if (args.title.isNotBlank()) return "$DEFAULT_TASK_LIST_LABEL: ${args.title}"
        return DEFAULT_TASK_LIST_LABEL
    }

    private fun extractTodoWriteLabel(args: JsonObject): String? {
        val todos = args["todos"] as? JsonArray ?: return null
        val inProgress =
            todos.firstOrNull { it.stringValue("status")?.equals("in_progress", true) == true }
        val inProgressLabel = inProgress?.stringValue("activeForm")?.trim().orEmpty()
        if (inProgressLabel.isNotBlank()) return inProgressLabel
        val title = args.stringValue("title")?.trim().orEmpty()
        if (title.isNotBlank()) return "$DEFAULT_TASK_LIST_LABEL: $title"
        return DEFAULT_TASK_LIST_LABEL
    }

    private fun todoWriteSummary(args: TodoWriteTool.Args): String {
        val pending = args.todos.count { it.status == TodoWriteTool.TodoStatus.PENDING }
        val inProgress = args.todos.count { it.status == TodoWriteTool.TodoStatus.IN_PROGRESS }
        val completed = args.todos.count { it.status == TodoWriteTool.TodoStatus.COMPLETED }
        return buildTodoWriteSummary(pending, inProgress, completed)
    }

    private fun extractTodoWriteSummary(args: JsonObject): String? {
        val todos = args["todos"] as? JsonArray ?: return null
        val pending = todos.count {
            (it as? JsonObject)?.stringValue("status")?.equals("pending", true) == true
        }
        val inProgress = todos.count {
            (it as? JsonObject)?.stringValue("status")?.equals("in_progress", true) == true
        }
        val completed = todos.count {
            (it as? JsonObject)?.stringValue("status")?.equals("completed", true) == true
        }
        return buildTodoWriteSummary(pending, inProgress, completed)
    }

    private fun buildTodoWriteSummary(pending: Int, inProgress: Int, completed: Int): String {
        return listOf(
            "$pending pending",
            "$inProgress active",
            "$completed done"
        ).joinToString(" · ")
    }

    private fun JsonObject.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonArray.firstOrNull(predicate: (JsonObject) -> Boolean): JsonObject? {
        for (element in this) {
            val obj = element as? JsonObject ?: continue
            if (predicate(obj)) return obj
        }
        return null
    }

    private fun createLibraryResolveDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val libraryName = when {
            args is ResolveLibraryIdTool.Args -> args.libraryName
            else -> "Unknown"
        }

        val badges = mutableListOf<Badge>()

        if (result is ResolveLibraryIdTool.Result.Success) {
            badges.add(
                Badge(
                    "${result.libraries.size} found",
                    JBColor.BLUE,
                    action = { showLibrariesDialog(result) }
                )
            )
        }

        return ToolCallDescriptor(
            kind = ToolKind.LIBRARY_RESOLVE,
            icon = AllIcons.General.Web,
            titlePrefix = "Library:",
            titleMain = libraryName,
            tooltip = "Resolve library: $libraryName",
            secondaryBadges = badges,
            args = args,
            result = result,
            projectId = projectId,
            detailText = (result as? ResolveLibraryIdTool.Result.Success)?.let {
                val noun = if (it.libraries.size == 1) "library" else "libraries"
                "${it.libraries.size} candidate $noun"
            },
            actions = if (result is ResolveLibraryIdTool.Result.Success) {
                listOf(
                    ToolAction("${result.libraries.size} libraries", AllIcons.Actions.Show) {
                        showLibrariesDialog(result)
                    }
                )
            } else {
                emptyList()
            }
        )
    }

    private fun createLibraryDocsDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val libraryId = when {
            args is GetLibraryDocsTool.Args -> args.context7CompatibleLibraryID
            else -> "Unknown"
        }

        return ToolCallDescriptor(
            kind = ToolKind.LIBRARY_DOCS,
            icon = AllIcons.General.Web,
            titlePrefix = "Docs:",
            titleMain = libraryId,
            tooltip = "Get library docs: $libraryId",
            secondaryBadges = buildDocsBadges(result),
            actions = if (result is GetLibraryDocsTool.Result.Success) {
                listOf(
                    ToolAction("Docs", AllIcons.Actions.Show) {
                        showTextDialog(
                            result.documentation,
                            "Documentation: ${result.libraryId}"
                        )
                    }
                )
            } else {
                emptyList()
            },
            args = args,
            result = result,
            projectId = projectId,
            detailText = (result as? GetLibraryDocsTool.Result.Success)?.libraryId
        )
    }

    private fun createDiagnosticsDescriptor(
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        val diagnosticsArgs = args as? DiagnosticsTool.Args
        val filePath = diagnosticsArgs?.filePath ?: ""
        val fileName = extractBaseName(filePath)
        val filterLabel = when (diagnosticsArgs?.filter) {
            DiagnosticsFilter.ALL -> "all"
            else -> "errors"
        }

        val badges = mutableListOf<Badge>()
        val actions = mutableListOf<ToolAction>()

        if (result is DiagnosticsTool.Result) {
            when {
                result.error != null -> badges.add(Badge("Error", JBColor.RED))
                else -> {
                    if (result.output.isNotBlank()) {
                        actions.add(
                            ToolAction(
                                "${result.diagnosticCount} $filterLabel",
                                AllIcons.Actions.Show
                            ) {
                                showTextDialog(result.output, "Diagnostics: $fileName")
                            }
                        )
                    }
                }
            }
        }

        return ToolCallDescriptor(
            kind = ToolKind.DIAGNOSTICS,
            icon = AllIcons.General.InspectionsOK,
            titlePrefix = "Diagnostics",
            titleMain = "",
            tooltip = "Diagnostics: $filePath ($filterLabel)",
            fileLink = FileLink(
                path = filePath,
                displayName = fileName,
                enabled = filePath.isNotBlank()
            ),
            secondaryBadges = badges,
            actions = actions,
            args = args,
            result = result,
            projectId = projectId,
            detailText = when (result) {
                is DiagnosticsTool.Result -> result.error
                    ?: if (result.output.isNotBlank()) "Diagnostics loaded" else "${result.diagnosticCount} $filterLabel"

                else -> null
            }
        )
    }

    private fun createOtherDescriptor(
        toolName: String,
        args: Any,
        result: Any?,
        projectId: String?
    ): ToolCallDescriptor {
        return ToolCallDescriptor(
            kind = ToolKind.OTHER,
            icon = AllIcons.Actions.Execute,
            titlePrefix = "",
            titleMain = toolName,
            tooltip = toolName,
            args = args,
            result = result,
            projectId = projectId
        )
    }

    private fun extractBaseName(filePath: String): String {
        return filePath.substringAfterLast('/')
    }

    private fun truncatePattern(pattern: String): String {
        return if (pattern.length > AgentUiConfig.GREP_PATTERN_MAX) {
            pattern.take(AgentUiConfig.GREP_PATTERN_MAX) + "..."
        } else {
            pattern
        }
    }

    private fun truncateQuery(query: String): String {
        return if (query.length > AgentUiConfig.WEB_QUERY_MAX) {
            query.take(AgentUiConfig.WEB_QUERY_MAX) + "..."
        } else {
            query
        }
    }

    private fun truncateCommand(command: String): String {
        return if (command.length > AgentUiConfig.BASH_CMD_MAX) {
            command.take(AgentUiConfig.BASH_CMD_MAX) + "..."
        } else {
            command
        }
    }

    private fun buildSearchDisplay(pattern: String, scope: String?): String {
        return if (scope.isNullOrBlank()) {
            "\"$pattern\""
        } else {
            "\"$pattern\" in $scope"
        }
    }

    private fun buildDocsBadges(result: Any?): List<Badge> =
        if (result is GetLibraryDocsTool.Result.Success) {
            listOf(Badge("docs", JBColor.BLUE))
        } else {
            emptyList()
        }

    private fun buildWebBadges(args: Any, result: Any?): List<Badge> {
        return when (result) {
            is WebSearchTool.Result -> {
                val argsObj = args as? WebSearchTool.Args
                val badges = mutableListOf(
                    Badge(
                        "${result.results.size} results",
                        JBColor.BLUE
                    )
                )
                if (argsObj != null && !argsObj.allowedDomains.isNullOrEmpty()) {
                    badges.add(Badge("${argsObj.allowedDomains.size} domains", JBColor.GRAY))
                }
                badges
            }

            is WebFetchTool.Result -> {
                val badges = mutableListOf<Badge>()
                if (result.error != null) {
                    badges.add(Badge("Error", JBColor.RED))
                } else {
                    result.statusCode?.let { badges.add(Badge("$it", JBColor.GRAY)) }
                }
                badges
            }

            else -> emptyList()
        }
    }

    private fun buildWebActions(result: Any?): List<ToolAction> {
        return when (result) {
            is WebSearchTool.Result -> listOf(
                ToolAction("${result.results.size} results", AllIcons.Actions.Show) {
                    showWebResultsDialog(result)
                }
            )

            is WebFetchTool.Result -> if (result.error == null) {
                listOf(
                    ToolAction("Content", AllIcons.Actions.Show) {
                        showWebFetchResultDialog(result)
                    }
                )
            } else {
                emptyList()
            }

            else -> emptyList()
        }
    }

    private fun showWebResultsDialog(result: WebSearchTool.Result) {
        val dialog = JDialog().apply {
            title = "Web Search Results"
            isModal = true
        }

        val content = buildString {
            if (result.results.isEmpty()) {
                appendLine("No search results found.")
            } else {
                result.results.forEachIndexed { index, searchResult ->
                    appendLine("${index + 1}. ${searchResult.title}")
                    appendLine("   URL: ${searchResult.url}")
                    appendLine("   ${searchResult.content}")
                    appendLine()
                }
            }
        }

        val textArea = UIUtil.createReadOnlyTextArea(content)
        val scrollPane = createScrollPaneWithBorder(textArea)
        val footerPanel = createDialogFooterPanel(dialog)
        showDialog(dialog, scrollPane, footerPanel)
    }

    private fun showWebFetchResultDialog(result: WebFetchTool.Result) {
        val dialog = JDialog().apply {
            title = "Web Fetch Result"
            isModal = true
        }

        val content = buildString {
            appendLine("Source URL: ${result.url}")
            result.finalUrl?.let { appendLine("Final URL: $it") }
            result.title?.let { appendLine("Title: $it") }
            result.statusCode?.let { appendLine("Status: $it") }
            result.contentType?.let { appendLine("Content-Type: $it") }
            result.usedSelector?.let { appendLine("Selector: $it") }
            appendLine()
            if (result.error != null) {
                appendLine("Error: ${result.error}")
            } else {
                append(result.markdown)
            }
        }

        val textArea = UIUtil.createReadOnlyTextArea(content)
        val scrollPane = createScrollPaneWithBorder(textArea)
        val footerPanel = createDialogFooterPanelWithCopy(dialog, content)
        showDialog(dialog, scrollPane, footerPanel)
    }

    private fun showLibrariesDialog(result: ResolveLibraryIdTool.Result.Success) {
        val content = buildString {
            if (result.libraries.isEmpty()) {
                appendLine("No libraries found for '${result.libraryName}'.")
                appendLine()
                appendLine("Please try with different search terms or check the library name spelling.")
            } else {
                appendLine("Available Libraries:")
                appendLine()
                result.libraries.forEachIndexed { index, library ->
                    appendLine("${index + 1}. ${library.name}")
                    appendLine("   Library ID: ${library.id}")
                    if (library.description.isNotBlank()) {
                        appendLine("   Description: ${library.description}")
                    }
                    appendLine("   Code Snippets: ${library.codeSnippets}")
                    appendLine("   Source Reputation: ${library.sourceReputation}")
                    appendLine("   Benchmark Score: ${library.benchmarkScore}")
                    if (!library.versions.isNullOrEmpty()) {
                        appendLine("   Available Versions: ${library.versions.joinToString(", ")}")
                    }
                    appendLine()
                }

                val topLibrary = result.libraries.maxByOrNull {
                    (it.benchmarkScore * 0.4 + it.codeSnippets * 0.3 + when (it.sourceReputation.lowercase()) {
                        "high" -> 30
                        "medium" -> 20
                        "low" -> 10
                        else -> 0
                    } * 0.3).toInt()
                }
                if (topLibrary != null) {
                    appendLine("Recommended Selection:")
                    appendLine()
                    appendLine("Library ID: ${topLibrary.id}")
                    appendLine("Name: ${topLibrary.name}")
                    appendLine("Reasoning: Highest combined score of benchmark (${topLibrary.benchmarkScore}), code snippets (${topLibrary.codeSnippets}), and source reputation (${topLibrary.sourceReputation})")
                }
            }
        }

        val textArea = UIUtil.createReadOnlyTextArea(content)
        val scrollPane = createScrollPaneWithBorder(textArea)
        val dialog = JDialog().apply {
            title = "Library Search Results"
            isModal = true
        }
        val footerPanel = createDialogFooterPanel(dialog)
        showDialog(dialog, scrollPane, footerPanel)
    }

    private fun extractFirstUrl(text: String): String? {
        return URL_REGEX.find(text)?.value
    }

    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""")
}
