package com.amrai.settings.mcp.form.details

import com.amrai.settings.mcp.McpServerDetailsState
import javax.swing.JComponent

interface McpDetailsPanel {
    fun getPanel(): JComponent
    fun updateData(details: McpServerDetails)
    fun remove(details: McpServerDetails)
    fun applyChanges()

    /**
     * Flushes in-flight edits of the editor for [details] (if already created) into that details
     * model, without validating or applying other entries.
     */
    fun applyChanges(details: McpServerDetails)

    /**
     * Restores editor fields of already created editors from their details models.
     */
    fun resetChanges()
}

data class McpServerDetails(
    val id: Long,
    var name: String,
    var command: String,
    var arguments: MutableList<String>,
    var environmentVariables: MutableMap<String, String>
) {
    constructor(state: McpServerDetailsState) : this(
        id = state.id,
        name = state.name ?: "New MCP Server",
        command = state.command ?: "npx",
        arguments = state.arguments.toMutableList(),
        environmentVariables = state.environmentVariables.toMutableMap()
    )

    /**
     * Returns a copy so that testing a connection never reads from a mutable object that the
     * editor fields may still be updating.
     */
    fun copy(): McpServerDetails = McpServerDetails(
        id = id,
        name = name,
        command = command,
        arguments = arguments.toMutableList(),
        environmentVariables = environmentVariables.toMutableMap()
    )
}