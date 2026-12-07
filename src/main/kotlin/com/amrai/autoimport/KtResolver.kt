package com.amrai.autoimport

import com.amrai.compat.PluginClassAvailability
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

/**
 * Entry point for Kotlin auto-import. Kotlin PSI is optional (GoLand without the Kotlin plugin),
 * so all direct Kotlin API access is delegated to a lazily loaded helper.
 */
internal class KtResolver : AutoImportResolver {

    private val delegate: KotlinPsiImportSupport by lazy { KotlinPsiImportSupport() }

    override fun supports(file: PsiFile): Boolean =
        PluginClassAvailability.isKotlinPsiAvailable && delegate.supports(file)

    override fun getUnresolvedImports(
        file: PsiFile,
        searchRange: TextRange
    ): Map<UnresolvedSymbol, List<String>> =
        if (PluginClassAvailability.isKotlinPsiAvailable) {
            delegate.getUnresolvedImports(file, searchRange)
        } else {
            emptyMap()
        }

    override fun applyImport(file: PsiFile, importFqn: String): Boolean =
        PluginClassAvailability.isKotlinPsiAvailable && delegate.applyImport(file, importFqn)
}
