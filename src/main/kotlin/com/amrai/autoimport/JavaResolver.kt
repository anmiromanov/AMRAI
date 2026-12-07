package com.amrai.autoimport

import com.amrai.compat.PluginClassAvailability
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

/**
 * Entry point for Java auto-import. It only touches Java PSI after verifying that the Java
 * plugin classes are present, so it is safe to construct on PyCharm/GoLand without Java support.
 */
internal class JavaResolver : AutoImportResolver {

    private val delegate: JavaPsiImportSupport by lazy { JavaPsiImportSupport() }

    override fun supports(file: PsiFile): Boolean =
        PluginClassAvailability.isJavaPsiAvailable && delegate.supports(file)

    override fun getUnresolvedImports(
        file: PsiFile,
        searchRange: TextRange
    ): Map<UnresolvedSymbol, List<String>> =
        if (PluginClassAvailability.isJavaPsiAvailable) {
            delegate.getUnresolvedImports(file, searchRange)
        } else {
            emptyMap()
        }

    override fun applyImport(file: PsiFile, importFqn: String): Boolean =
        PluginClassAvailability.isJavaPsiAvailable && delegate.applyImport(file, importFqn)
}
