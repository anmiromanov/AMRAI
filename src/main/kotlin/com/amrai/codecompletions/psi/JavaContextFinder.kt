package com.amrai.codecompletions.psi

import com.intellij.openapi.roots.JdkUtils
import com.intellij.psi.*
import com.intellij.psi.impl.source.PsiClassReferenceType
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.PsiTypesUtil
import com.amrai.codecompletions.ContextElement
import com.amrai.codecompletions.InfillContext
import kotlinx.collections.immutable.toImmutableSet


class JavaContextFinder : LanguageContextFinder {

    /**
     * Finds enclosing [PsiMethod] or [PsiClass] of [psiElement] and
     * determines source code files of all referenced classes or methods.
     */
    override fun findContext(psiElement: PsiElement): InfillContext {
        val enclosingElement = findEnclosingElement(psiElement)
        val relevantElements = findRelevantElements(enclosingElement, enclosingElement)
        val psiTargets = relevantElements.map { findPsiTarget(it) }.flatten().distinct()
        val sourceElements = psiTargets.mapNotNull { findSourceElement(it) }
        return InfillContext(
            ContextElement(enclosingElement),
            sourceElements.map { ContextElement(it) }.toSet()
        )
    }

    private fun findEnclosingElement(psiElement: PsiElement): PsiElement =
        findEnclosingContext(psiElement)
            ?: PsiTreeUtil.prevCodeLeaf(psiElement)?.let { findEnclosingContext(it) } ?: psiElement

    fun findEnclosingContext(psiElement: PsiElement) =
        PsiTreeUtil.findFirstContext(psiElement, true) { it is PsiMethod || it is PsiClass }


    private fun findRelevantElements(
        psiElement: Collection<PsiElement>,
        rootElement: PsiElement
    ): Set<PsiElement> = psiElement.map { findRelevantElements(it, rootElement) }.flatten()
        .distinctBy { it.text }.toSet()

    /**
     * Finds relevant [PsiTypeElement]s, [PsiMethodCallExpression]s and [PsiField]s that are used inside of [psiElement].
     * If [psiElement] is a [PsiMethod] inside of a [PsiClass] it also adds all class and instance fields.
     * If [psiElement] is a [PsiClass] it adds declarations of its fields located in the same file.
     */
    fun findRelevantElements(psiElement: PsiElement, rootElement: PsiElement): Set<PsiElement> {
        val resultSet = mutableSetOf<PsiElement>()
        psiElement.accept(RelevantElementsVisitor(resultSet, rootElement))
        return resultSet.distinctBy { it.text }.toImmutableSet()
    }

    private inner class RelevantElementsVisitor(
        private val resultSet: MutableSet<PsiElement>,
        private val rootElement: PsiElement
    ) : PsiRecursiveElementWalkingVisitor() {
        override fun visitElement(element: PsiElement) {
            when (element) {
                is PsiTypeElement, is PsiMethodCallExpression -> resultSet.add(element)
                is PsiField -> {
                    if (isSameFileAsRoot(element)) {
                        resultSet.add(element)
                        super.visitElement(element)
                    }
                }
                is PsiClass -> {
                    if (element == rootElement) {
                        // add declarations of class fields located in the same file as the enclosing element
                        resultSet.addAll(
                            findRelevantElements(
                                element.allFields.filter { isSameFileAsRoot(it) },
                                rootElement
                            )
                        )
                    }
                    super.visitElement(element)
                }
                is PsiMethod -> {
                    if (rootElement is PsiClass) {
                        // If the cursor was not inside a PsiMethod but inside a PsiClass, do not look into the method
                        return
                    }
                    val enclosingContext = findEnclosingContext(element)
                    if (enclosingContext is PsiClass) {
                        // add class and instance fields of enclosing class, declarations are read from the same file
                        resultSet.addAll(
                            findRelevantElements(
                                enclosingContext.allFields.filter { isSameFileAsRoot(it) },
                                rootElement
                            )
                        )
                    }
                    super.visitElement(element)
                }

                else -> super.visitElement(element)
            }
        }

        private fun isSameFileAsRoot(element: PsiElement): Boolean =
            element.containingFile == rootElement.containingFile
    }

    /**
     * Finds [PsiTarget]s to references used inside of [psiElement].
     */
    private fun findPsiTarget(psiElement: PsiElement): Set<PsiTarget> {
        return when (psiElement) {
            is PsiField -> resolveTypeTargets(psiElement.type)

            is PsiTypeElement -> resolveTypeTargets(psiElement.type)

            is PsiMethodCallExpression -> psiElement.resolveMethod()?.let { setOf(it) }
                ?: emptySet()

            is PsiReferenceExpression -> {
                val resolvedTarget = psiElement.resolve()
                if (resolvedTarget is PsiTarget) setOf(resolvedTarget) else emptySet()
            }

            else -> emptySet()
        }
    }

    private fun resolveTypeTargets(type: PsiType): Set<PsiTarget> {
        val clazz = PsiTypesUtil.getPsiClass(type) ?: return emptySet()
        // Include generic types, e.g. String for List<String>
        if (type is PsiClassReferenceType && type.parameters.isNotEmpty()) {
            return setOf(clazz).plus(
                type.parameters
                    .filterIsInstance<PsiClassReferenceType>()
                    .mapNotNull { it.resolve() }
            )
        }
        return setOf(clazz)
    }

    private fun findSourceElement(psiTarget: PsiTarget): PsiElement? {
        return if (psiTarget.canNavigateToSource()
            && JdkUtils.getJdkForElement(psiTarget.navigationElement) == null
        ) {
            psiTarget.navigationElement
        } else {
            null
        }
    }
}
