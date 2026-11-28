package com.amrai.settings.mcp.form

import com.amrai.settings.mcp.McpServerDetailsState
import com.amrai.settings.mcp.form.details.McpServerDetails

object McpFormUtil {
    fun McpServerDetails.toState(): McpServerDetailsState {
        val state = McpServerDetailsState()
        state.id = this.id
        state.name = this.name
        state.command = this.command
        state.arguments = this.arguments.toMutableList()
        state.environmentVariables = this.environmentVariables.toMutableMap()
        return state
    }

    fun McpServerDetails.applyTo(state: McpServerDetailsState) {
        state.name = this.name
        state.command = this.command
        state.arguments = this.arguments.toMutableList()
        state.environmentVariables = this.environmentVariables.toMutableMap()
    }
}