package com.amrai.ui.jcef

import com.amrai.toolwindow.chat.ui.MermaidPreview
import com.intellij.ui.jcef.JBCefBrowser
import javax.swing.JComponent

/**
 * JCEF-backed Mermaid preview. Loaded only when [JcefSupport.isSupported] is true.
 */
internal class JcefMermaidPreview : MermaidPreview {

    private val browser = JBCefBrowser("about:blank")

    override val component: JComponent
        get() = browser.component

    override fun loadHtml(html: String) {
        browser.loadHTML(html)
    }

    override fun dispose() {
        browser.dispose()
    }
}
