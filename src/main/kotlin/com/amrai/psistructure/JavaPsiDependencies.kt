package com.amrai.psistructure

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiJavaFile

/**
 * Extracts type names from Java files. Loaded only when Java PSI is available.
 */
internal object JavaPsiDependencies {

    fun collectTypes(file: PsiElement): List<String> {
        if (file !is PsiJavaFile) return emptyList()
        return file.classes.map { javaClass -> "${file.packageName}.${javaClass.name}" }
    }
}
