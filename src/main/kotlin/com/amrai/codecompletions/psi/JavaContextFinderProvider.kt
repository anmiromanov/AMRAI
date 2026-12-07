package com.amrai.codecompletions.psi

import com.intellij.openapi.application.ApplicationManager

/**
 * Resolves the Java context finder only when the Java plugin is present.
 * Isolated from [CompletionContextService] so that Java PSI classes are never loaded on other IDEs.
 */
internal object JavaContextFinderProvider {
    fun get(): LanguageContextFinder? =
        ApplicationManager.getApplication().getService(JavaContextFinder::class.java)
}
