package com.amrai.toolwindow.chat.ui

import com.amrai.ui.jcef.JcefMermaidPreview
import com.amrai.ui.jcef.JcefSupport

object MermaidPreviewFactory {
    fun create(): MermaidPreview? =
        if (JcefSupport.isSupported) runCatching { JcefMermaidPreview() }.getOrNull() else null
}
