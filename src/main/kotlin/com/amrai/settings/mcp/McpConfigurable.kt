package com.amrai.settings.mcp

import com.intellij.openapi.options.Configurable
import com.amrai.settings.mcp.form.McpForm
import javax.swing.JComponent

class McpConfigurable : Configurable {

    private lateinit var component: McpForm

    override fun getDisplayName(): String {
        return "AMRAI: MCP Servers"
    }

    override fun createComponent(): JComponent {
        component = McpForm()
        return component.createPanel()
    }

    override fun isModified(): Boolean = component.isModified()

    override fun apply() {
        component.applyChanges()
    }

    override fun reset() {
        component.resetChanges()
    }
}