package com.amrai.autoimport

import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache

/**
 * Java PSI based lookup used by the Kotlin resolver. Loaded only when Java PSI is available.
 */
internal object JavaCandidateLookup {

    fun findCandidates(name: String, file: PsiFile): List<String> {
        val project = file.project
        val scope = GlobalSearchScope.allScope(project)
        val facade = JavaPsiFacade.getInstance(project)

        val fromFacade = facade.findClasses(name, scope).mapNotNull { it.qualifiedName }
        val fromShortNamesCache = PsiShortNamesCache.getInstance(project)
            .getClassesByName(name, scope)
            .mapNotNull { it.qualifiedName }

        return fromFacade + fromShortNamesCache
    }
}
