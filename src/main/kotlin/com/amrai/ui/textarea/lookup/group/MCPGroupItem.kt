package com.amrai.ui.textarea.lookup.group

import com.intellij.openapi.components.service
import com.amrai.CodeGPTBundle
import com.amrai.Icons
import com.amrai.settings.mcp.McpSettings
import com.amrai.ui.textarea.header.tag.McpTagDetails
import com.amrai.ui.textarea.header.tag.TagManager
import com.amrai.ui.textarea.lookup.LookupActionItem
import com.amrai.ui.textarea.lookup.action.mcp.AddMcpServerActionItem
import com.amrai.ui.textarea.lookup.action.mcp.McpServerActionItem
import javax.swing.Icon

class MCPGroupItem(
    private val tagManager: TagManager,
) : AbstractLookupGroupItem() {

    override val displayName: String = CodeGPTBundle.get("suggestionGroupItem.mcp.displayName")
    override val icon: Icon = Icons.MCP

    override suspend fun getLookupItems(searchText: String): List<LookupActionItem> {
        val mcpSettings = service<McpSettings>()
        val attachedServerIds = tagManager.getTags()
            .filterIsInstance<McpTagDetails>()
            .map { it.serverId }
            .toSet()

        val items = mutableListOf<LookupActionItem>()

        items.add(AddMcpServerActionItem())

        val availableServers = mcpSettings.state.servers
            .filter { serverDetails ->
                !attachedServerIds.contains(serverDetails.id.toString()) &&
                        (searchText.isEmpty() || serverDetails.name?.contains(
                            searchText,
                            true
                        ) == true)
            }
            .map { McpServerActionItem(it) }
            .take(9) // Take 9 to leave room for AddMcpServerActionItem

        items.addAll(availableServers)

        return items
    }
}
