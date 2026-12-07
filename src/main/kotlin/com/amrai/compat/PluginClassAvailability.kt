package com.amrai.compat

/**
 * Detects classes provided by optional IDE plugins/modules without triggering a [NoClassDefFoundError].
 *
 * Use these flags before touching any optional API (Java PSI, Kotlin PSI, JCEF). The class lookups are
 * performed with [Class.forName] and do not initialize the target classes.
 */
object PluginClassAvailability {

    fun isClassPresent(className: String): Boolean = runCatching {
        Class.forName(className, false, PluginClassAvailability::class.java.classLoader)
    }.isSuccess

    val isJavaPsiAvailable: Boolean by lazy {
        isClassPresent("com.intellij.psi.PsiJavaFile") &&
            isClassPresent("com.intellij.psi.JavaPsiFacade") &&
            isClassPresent("com.intellij.psi.search.PsiShortNamesCache") &&
            isClassPresent("com.intellij.psi.codeStyle.JavaCodeStyleManager")
    }

    val isKotlinPsiAvailable: Boolean by lazy {
        isClassPresent("org.jetbrains.kotlin.psi.KtFile")
    }

    val isJcefAvailable: Boolean by lazy {
        isClassPresent("com.intellij.ui.jcef.JBCefApp") &&
            isClassPresent("com.intellij.ui.jcef.JBCefBrowser")
    }
}
