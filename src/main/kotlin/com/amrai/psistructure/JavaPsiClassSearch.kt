package com.amrai.psistructure

import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiShortNamesCache
import org.jetbrains.kotlin.asJava.classes.KtLightClass

/**
 * Java PSI based class search used by the Kotlin structure analyzer. Loaded only when Java PSI is available.
 */
internal object JavaPsiClassSearch {

    fun findFilesByQualifiedName(project: Project, fqName: String): List<PsiFile> {
        val shortName = fqName.substringAfterLast('.')
        val classes = PsiShortNamesCache.getInstance(project)
            .getClassesByName(shortName, GlobalSearchScope.projectScope(project))

        return classes.mapNotNull { psiClass ->
            when {
                psiClass is KtLightClass -> {
                    val classQualifiedName = psiClass.kotlinOrigin?.fqName?.asString()
                    if (classQualifiedName == fqName) {
                        psiClass.kotlinOrigin?.containingKtFile
                    } else {
                        null
                    }
                }

                else -> {
                    if (psiClass.qualifiedName == fqName) {
                        psiClass.containingFile
                    } else {
                        null
                    }
                }
            }
        }
    }
}
