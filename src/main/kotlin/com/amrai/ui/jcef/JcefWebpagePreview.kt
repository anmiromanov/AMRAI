package com.amrai.ui.jcef

import com.intellij.ui.jcef.JBCefApp
import org.cef.browser.CefRendering
import java.awt.Component

/**
 * Creates an embedded browser component for the web search preview popup.
 * Loaded only when [JcefSupport.isSupported] is true.
 */
internal object JcefWebpagePreview {
    fun createComponent(url: String): Component? = runCatching {
        JBCefApp.getInstance()
            .createClient()
            .cefClient
            .createBrowser(url, CefRendering.DEFAULT, false, null)
            .uiComponent
    }.getOrNull()
}
