package com.amrai.toolwindow.chat.ui

import com.intellij.openapi.Disposable
import javax.swing.JComponent

/**
 * Abstraction over the Mermaid preview component so that JCEF-specific classes are never
 * referenced on IDE builds without the JCEF module.
 */
interface MermaidPreview : Disposable {
    val component: JComponent
    fun loadHtml(html: String)
}
