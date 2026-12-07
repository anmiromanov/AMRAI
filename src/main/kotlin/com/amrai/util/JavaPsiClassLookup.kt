package com.amrai.util

import com.intellij.openapi.project.Project
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.search.GlobalSearchScope

/**
 * Java PSI class lookup. Loaded only when the Java plugin is available.
 */
internal object JavaPsiClassLookup {

    fun findClass(project: Project, className: String): PsiClass? {
        val facade = JavaPsiFacade.getInstance(project)
        val projectScope = GlobalSearchScope.projectScope(project)
        val allScope = GlobalSearchScope.allScope(project)
        return facade.findClass(className, projectScope)
            ?: facade.findClass(className, allScope)
    }
}
