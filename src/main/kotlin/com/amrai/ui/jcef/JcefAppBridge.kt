package com.amrai.ui.jcef

import com.intellij.ui.jcef.JBCefApp

/**
 * Isolates the direct JCEF API access. This class must be loaded only after
 * [com.amrai.compat.PluginClassAvailability.isJcefAvailable] is known to be true.
 */
internal object JcefAppBridge {
    fun isSupported(): Boolean = JBCefApp.isSupported()
}
