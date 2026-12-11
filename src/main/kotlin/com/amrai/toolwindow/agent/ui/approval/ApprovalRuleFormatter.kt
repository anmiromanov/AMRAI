package com.amrai.toolwindow.agent.ui.approval

import java.nio.file.Paths

object ApprovalRuleFormatter {

    fun format(toolName: String?, target: String?, basePath: String?): String? {
        val tool = toolName?.trim().orEmpty()
        val specifier = specifier(toolName, target, basePath) ?: return null
        return "$tool($specifier)"
    }

    fun specifier(toolName: String?, target: String?, basePath: String?): String? {
        val tool = toolName?.trim().orEmpty()
        val raw = target?.trim().orEmpty()
        if (tool.isEmpty() || raw.isEmpty()) return null
        // Commands are not paths: keep the exact text, no globbing or normalization.
        if (tool.equals("Bash", ignoreCase = true)) return raw

        val normalized = try {
            Paths.get(raw).normalize().toString().replace('\\', '/')
        } catch (_: Exception) {
            raw.replace('\\', '/')
        }
        val base = basePath?.replace('\\', '/')?.trimEnd('/').orEmpty()
        return if (base.isNotEmpty() && normalized.startsWith("$base/")) {
            normalized.removePrefix("$base/")
        } else {
            normalized
        }
    }
}
