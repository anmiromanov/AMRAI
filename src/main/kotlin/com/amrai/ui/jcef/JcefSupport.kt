package com.amrai.ui.jcef

import com.amrai.compat.PluginClassAvailability
import com.intellij.openapi.application.ApplicationManager

/**
 * JCEF availability facade that is safe to reference on IDEs without the JCEF module.
 * The actual JCEF API is only touched after the class availability check.
 */
object JcefSupport {
    val isSupported: Boolean by lazy {
        PluginClassAvailability.isJcefAvailable &&
            ApplicationManager.getApplication() != null &&
            runCatching { JcefAppBridge.isSupported() }.getOrDefault(false)
    }
}
