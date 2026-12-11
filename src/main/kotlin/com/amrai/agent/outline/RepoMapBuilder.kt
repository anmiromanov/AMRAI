package com.amrai.agent.outline

import com.amrai.settings.ProxyAISettingsService
import com.amrai.tokens.countTokens
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import java.nio.charset.StandardCharsets

data class RepoMap(
    val text: String,
    val fileCount: Int,
    val symbolCount: Int,
    val tokenCount: Int,
    val truncated: Boolean,
) {
    companion object {
        val EMPTY = RepoMap("", 0, 0, 0, false)
    }
}

/**
 * Builds a compact, deterministic project map within a token budget.
 */
class RepoMapBuilder(private val project: Project) {

    private data class FileEntry(val path: String, val symbols: List<OutlineNode>)

    fun build(
        path: String? = null,
        fileType: String? = null,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
    ): RepoMap {
        val basePath = project.basePath ?: return RepoMap.EMPTY
        val budget = maxTokens.coerceIn(MIN_TOKENS, MAX_TOKENS)
        val entries = ReadAction.compute<List<FileEntry>, RuntimeException> {
            collect(basePath, path, fileType)
        }
        if (entries.isEmpty()) return RepoMap.EMPTY

        val selected = selectWithinBudget(entries, budget)
        val text = render(selected)
        return RepoMap(
            text = text,
            fileCount = selected.size,
            symbolCount = selected.sumOf { it.symbols.size },
            tokenCount = text.countTokens(),
            truncated = selected.size < entries.size,
        )
    }

    private fun collect(basePath: String, path: String?, fileType: String?): List<FileEntry> {
        val base = basePath.replace('\\', '/').trimEnd('/')
        val relativeFilter = path?.replace('\\', '/')?.trim()?.trim('/')?.let { raw ->
            if (raw.startsWith("$base/")) raw.removePrefix("$base/") else raw
        }?.takeIf { it.isNotEmpty() }
        val extensionFilter = fileType?.let(::normalizeExtension)

        val settings = project.service<ProxyAISettingsService>()
        val contentRoots = ProjectRootManager.getInstance(project).contentRoots
        val entries = mutableListOf<FileEntry>()

        ProjectFileIndex.getInstance(project).iterateContent { file ->
            ProgressManager.checkCanceled()
            if (entries.size >= MAX_FILES) return@iterateContent false
            if (file.isDirectory || file.fileType.isBinary) return@iterateContent true

            val relativePath = relativePath(file, contentRoots) ?: return@iterateContent true

            if (isExcluded(relativePath)) return@iterateContent true
            val extension = file.extension?.lowercase() ?: return@iterateContent true
            if (extension !in CODE_EXTENSIONS) return@iterateContent true
            if (extensionFilter != null && extension != extensionFilter) return@iterateContent true
            if (relativeFilter != null && relativePath != relativeFilter && !relativePath.startsWith("$relativeFilter/")) {
                return@iterateContent true
            }
            if (settings.isPathIgnored(file.path)) return@iterateContent true

            val text = readText(file) ?: return@iterateContent true
            val symbols = FileOutlineProvider.scanText(text)
            if (symbols.isNotEmpty()) entries += FileEntry(relativePath, symbols)
            true
        }

        entries.sortBy { it.path }
        return entries
    }

    private fun selectWithinBudget(entries: List<FileEntry>, budget: Int): List<FileEntry> {
        // Keep symbol-rich files first, then fill the remaining budget.
        val ranked = entries.sortedWith(compareByDescending<FileEntry> { it.symbols.size }.thenBy { it.path })
        val selected = mutableListOf<FileEntry>()
        var estimatedTokens = 0
        for (entry in ranked) {
            val cost = blockFor(entry).countTokens()
            if (estimatedTokens + cost > budget) continue
            selected += entry
            estimatedTokens += cost
        }

        selected.sortBy { it.path }
        while (selected.isNotEmpty() && render(selected).countTokens() > budget) {
            val lowest = selected.minWithOrNull(
                compareBy<FileEntry> { it.symbols.size }.thenByDescending { it.path }
            ) ?: break
            selected.remove(lowest)
        }
        return selected
    }

    private fun render(entries: List<FileEntry>): String {
        if (entries.isEmpty()) return ""
        return buildString {
            val byDirectory = entries.groupBy { it.path.substringBeforeLast('/', "") }.toSortedMap()
            for ((directory, files) in byDirectory) {
                if (directory.isNotEmpty()) appendLine("$directory/")
                for (file in files) {
                    appendLine(if (directory.isEmpty()) file.path else "  ${file.path.substringAfterLast('/')}")
                    for (symbol in file.symbols) {
                        appendLine("    ${symbol.signature ?: symbol.name} (${symbol.kind})")
                    }
                }
            }
        }.trimEnd()
    }

    private fun blockFor(entry: FileEntry): String = buildString {
        appendLine(entry.path.substringAfterLast('/'))
        for (symbol in entry.symbols) {
            appendLine("  ${symbol.signature ?: symbol.name} (${symbol.kind})")
        }
    }

    private fun readText(file: VirtualFile): String? = try {
        if (file.length > MAX_FILE_BYTES) null else String(file.contentsToByteArray(), StandardCharsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    companion object {
        const val DEFAULT_MAX_TOKENS = 8_000
        private const val MIN_TOKENS = 200
        private const val MAX_TOKENS = 32_000
        private const val MAX_FILES = 2_000
        private const val MAX_FILE_BYTES = 512 * 1024L

        private val EXCLUDED_DIRS = setOf(
            "build", "out", ".gradle", "node_modules", ".git", ".idea", "target", "dist"
        )
        private val CODE_EXTENSIONS = setOf(
            "kt", "kts", "java", "js", "jsx", "ts", "tsx", "py", "go", "rs", "c", "h", "cc",
            "cpp", "hpp", "cs", "rb", "php", "swift", "scala", "sh", "sql", "lua", "dart", "ex", "exs"
        )
        private val EXTENSION_ALIASES = mapOf(
            "kotlin" to "kt",
            "python" to "py",
            "javascript" to "js",
            "typescript" to "ts",
            "rust" to "rs",
            "c++" to "cpp",
        )

        private fun normalizeExtension(raw: String): String {
            val extension = raw.lowercase().removePrefix(".")
            return EXTENSION_ALIASES[extension] ?: extension
        }

        private fun isExcluded(relativePath: String): Boolean =
            relativePath.split('/').any { it in EXCLUDED_DIRS }

        private fun relativePath(file: VirtualFile, contentRoots: Array<VirtualFile>): String? {
            for (root in contentRoots) {
                if (VfsUtilCore.isAncestor(root, file, false)) {
                    return VfsUtilCore.getRelativePath(file, root, '/')
                }
            }
            return null
        }
    }
}
