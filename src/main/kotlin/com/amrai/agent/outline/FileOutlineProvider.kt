package com.amrai.agent.outline

import com.intellij.ide.structureView.StructureViewBuilder
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiField
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiMethod
import java.nio.charset.StandardCharsets

data class OutlineNode(
    val kind: String,
    val name: String,
    val signature: String?,
    val startLine: Int,
    val endLine: Int,
    val children: List<OutlineNode>,
)

data class FileOutline(
    val nodes: List<OutlineNode>,
    val degraded: Boolean,
) {
    val symbolCount: Int get() = nodes.sumOf { it.symbolCount() }
}

private fun OutlineNode.symbolCount(): Int = 1 + children.sumOf { it.symbolCount() }

/**
 * Builds a compact structure outline for a file: structure view when available, regex scan otherwise.
 */
object FileOutlineProvider {
    const val DEFAULT_MAX_DEPTH = 3
    private const val MAX_ANALYZE_BYTES = 1_000_000L
    private const val MAX_SCAN_CHARS = 1_000_000
    private const val MAX_SCAN_NODES = 2000
    private const val MAX_SIGNATURE_CHARS = 160

    private val logger = thisLogger()

    private val typePattern = Regex(
        """^\s*(?:(?:public|private|protected|internal|abstract|open|sealed|data|final|static|inner|value|annotation|export|default)\s+)*(class|interface|enum|record|object|struct|trait|type|impl)\s+([A-Za-z_]\w*)"""
    )
    private val functionPattern = Regex(
        """^\s*(?:(?:public|private|protected|internal|abstract|open|override|suspend|inline|operator|infix|external|tailrec|static|final|async|export|default)\s+)*(fun|function|def|func|fn)\s+([A-Za-z_]\w*)"""
    )
    private val methodPattern = Regex(
        """^\s*(?:(?:public|private|protected|static|final|abstract|synchronized|native|default)\s+)+[\w<>\[\],.?]+\s+([A-Za-z_]\w*)\s*\("""
    )

    fun buildOutline(
        project: Project,
        file: VirtualFile,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
    ): FileOutline {
        if (file.fileType.isBinary || file.length > MAX_ANALYZE_BYTES) {
            return FileOutline(emptyList(), degraded = true)
        }
        return try {
            if (DumbService.isDumb(project)) {
                fallback(file)
            } else {
                ReadAction.compute<FileOutline, RuntimeException> {
                    buildFromStructureView(project, file, maxDepth)
                }
            }
        } catch (e: Exception) {
            logger.debug("Structure view outline failed for ${file.path}", e)
            fallback(file)
        }
    }

    fun render(outline: FileOutline, signaturesOnly: Boolean): String {
        if (outline.nodes.isEmpty()) return ""
        val lines = mutableListOf<String>()
        fun append(node: OutlineNode, depth: Int) {
            val prefix = if (signaturesOnly) "" else "  ".repeat(depth)
            val text = node.signature ?: node.name
            lines += "$prefix$text (${node.kind}) [${node.startLine}-${node.endLine}]"
            node.children.forEach { append(it, depth + 1) }
        }
        outline.nodes.forEach { append(it, 0) }
        return lines.joinToString("\n")
    }

    /**
     * Regex scan used as a fallback and by the repo map, where parsing every file with PSI is too expensive.
     * shortcut: regex scan misses languages without fun/def/class keywords, upgrade when repo map fidelity matters.
     */
    fun scanText(text: String): List<OutlineNode> {
        val nodes = mutableListOf<OutlineNode>()
        val limit = minOf(text.length, MAX_SCAN_CHARS)
        var lineNumber = 0
        var position = 0
        while (position < limit && nodes.size < MAX_SCAN_NODES) {
            val lineEnd = text.indexOf('\n', position).let { if (it < 0 || it > limit) limit else it }
            val line = text.substring(position, lineEnd)
            lineNumber++
            val node = scanLine(line, lineNumber)
            if (node != null) nodes += node
            position = lineEnd + 1
        }
        return nodes
    }

    private fun scanLine(line: String, lineNumber: Int): OutlineNode? {
        typePattern.find(line)?.let { match ->
            return node(match.groupValues[1], match.groupValues[2], line, lineNumber)
        }
        functionPattern.find(line)?.let { match ->
            return node("function", match.groupValues[2], line, lineNumber)
        }
        methodPattern.find(line)?.let { match ->
            return node("method", match.groupValues[1], line, lineNumber)
        }
        return null
    }

    private fun node(kind: String, name: String, line: String, lineNumber: Int): OutlineNode {
        val signature = line.trim().take(MAX_SIGNATURE_CHARS).takeIf { it != name }
        return OutlineNode(kind, name, signature, lineNumber, lineNumber, emptyList())
    }

    private fun buildFromStructureView(project: Project, file: VirtualFile, maxDepth: Int): FileOutline {
        val psiFile = PsiManager.getInstance(project).findFile(file) ?: return fallback(file)
        val builder = StructureViewBuilder.PROVIDER.getStructureViewBuilder(file.fileType, file, project)
            ?: return fallback(file)
        val model = (builder as? TreeBasedStructureViewBuilder)?.createStructureViewModel(null)
            ?: return fallback(file)
        return try {
            val document = PsiDocumentManager.getInstance(project).getDocument(psiFile)
            val nodes = model.root.children.mapNotNull { toNode(it, document, 1, maxDepth) }
            if (nodes.isEmpty()) fallback(file) else FileOutline(nodes, degraded = false)
        } finally {
            model.dispose()
        }
    }

    private fun toNode(element: TreeElement, document: Document?, depth: Int, maxDepth: Int): OutlineNode? {
        val value = (element as? StructureViewTreeElement)?.value ?: return null
        if (value is PsiFile) return null
        val presentationText = element.presentation?.presentableText?.trim().orEmpty()
        if (presentationText.isEmpty()) return null
        val name = presentationText.substringBefore('(').substringBefore(':').trim()
        if (name.isEmpty()) return null

        val range = (value as? PsiElement)?.textRange
        val startLine = range?.let { lineOf(document, it.startOffset) } ?: 0
        val endLine = range?.let { lineOf(document, it.endOffset) } ?: startLine
        val children = if (depth < maxDepth) {
            element.children.mapNotNull { toNode(it, document, depth + 1, maxDepth) }
        } else {
            emptyList()
        }
        return OutlineNode(
            kind = kindOf(value),
            name = name,
            signature = presentationText.takeIf { it != name },
            startLine = startLine,
            endLine = endLine,
            children = children,
        )
    }

    private fun lineOf(document: Document?, offset: Int): Int =
        document?.let { it.getLineNumber(offset.coerceIn(0, it.textLength)) + 1 } ?: 0

    private fun kindOf(value: Any?): String = when (value) {
        is PsiClass -> when {
            value.isAnnotationType -> "annotation"
            value.isEnum -> "enum"
            value.isInterface -> "interface"
            value.isRecord -> "record"
            else -> "class"
        }

        is PsiMethod -> if (value.isConstructor) "constructor" else "method"
        is PsiField -> "field"
        else -> {
            val simpleName = value?.javaClass?.simpleName?.lowercase().orEmpty()
            when {
                "function" in simpleName -> "function"
                "property" in simpleName -> "property"
                "constructor" in simpleName -> "constructor"
                "class" in simpleName || "object" in simpleName -> "class"
                "method" in simpleName -> "method"
                "field" in simpleName -> "field"
                else -> "element"
            }
        }
    }

    private fun fallback(file: VirtualFile): FileOutline = try {
        val text = String(file.contentsToByteArray(), StandardCharsets.UTF_8)
        FileOutline(scanText(text), degraded = true)
    } catch (e: Exception) {
        logger.debug("Failed to read ${file.path} for outline fallback", e)
        FileOutline(emptyList(), degraded = true)
    }
}
