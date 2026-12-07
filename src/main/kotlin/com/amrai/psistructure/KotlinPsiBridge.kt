package com.amrai.psistructure

import com.intellij.psi.PsiFile
import com.amrai.psistructure.models.ClassStructure
import org.jetbrains.kotlin.psi.KtFile

/**
 * Isolates Kotlin PSI access for the structure provider. Loaded only when the Kotlin plugin is present.
 */
internal object KotlinPsiBridge {

    fun isKotlinFile(file: PsiFile?): Boolean = file is KtFile

    fun analyze(file: PsiFile?, psiFileQueue: PsiFileDepthQueue): Set<ClassStructure> {
        if (file !is KtFile) return emptySet()
        return KotlinFileAnalyzer(
            psiFileQueue = psiFileQueue,
            ktFile = file,
        ).analyze()
    }
}
