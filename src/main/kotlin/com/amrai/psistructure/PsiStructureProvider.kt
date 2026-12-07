@file:Suppress("DEPRECATION", "DEPRECATION_ERROR")

package com.amrai.psistructure

import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiFile
import com.intellij.util.io.await
import com.amrai.compat.PluginClassAvailability
import com.amrai.psistructure.models.ClassStructure
import kotlinx.coroutines.*
import kotlin.coroutines.cancellation.CancellationException

class PsiStructureProvider {

    suspend fun get(
        psiFiles: List<PsiFile>,
        analyzeDepth: Int,
    ): Set<ClassStructure> {
        val physicalPsiFiles = psiFiles.filter { psiFile ->
            psiFile.virtualFile?.isValid == true
        }
        if (physicalPsiFiles.isEmpty()) {
            return emptySet()
        }

        var result: Set<ClassStructure>? = null
        var attempts = 0
        val maxAttempts = 5

        val kotlinFileAnalyzerAvailable: Boolean = PluginClassAvailability.isKotlinPsiAvailable

        while (result == null && attempts < maxAttempts) {
            attempts++
            try {
                val project = physicalPsiFiles
                    .map { it.project }
                    .firstOrNull { !it.isDisposed } ?: error("Project not available")

                val coroutineContext = currentCoroutineContext()
                val future = ReadAction.nonBlocking<Set<ClassStructure>> {
                    val classStructureSet = mutableSetOf<ClassStructure>()
                    val processedPsiFiles = mutableSetOf<PsiFile?>()
                    val psiFileDepthQueue = PsiFileDepthQueue(physicalPsiFiles, analyzeDepth)

                    while (true) {
                        coroutineContext.ensureActive()

                        val psiFile = psiFileDepthQueue.pop()

                        when {
                            processedPsiFiles.contains(psiFile) -> Unit

                            kotlinFileAnalyzerAvailable && KotlinPsiBridge.isKotlinFile(psiFile) -> {
                                classStructureSet.addAll(
                                    KotlinPsiBridge.analyze(psiFile, psiFileDepthQueue)
                                )
                                processedPsiFiles.add(psiFile)
                            }

                            psiFile == null -> break
                        }
                    }

                    classStructureSet.toSet()
                }
                    .inSmartMode(project)
                    .coalesceBy(this@PsiStructureProvider)
                    .submit(Dispatchers.Default.asExecutor())

                result = future.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(DELAY_RESTART_READ_ACTION)
            }
        }

        return result ?: emptySet()
    }

    private companion object {
        const val DELAY_RESTART_READ_ACTION = 200L
    }
}
