package com.amrai.toolwindow.agent.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.util.messages.MessageBusConnection
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.amrai.toolwindow.agent.AgentSession
import com.amrai.toolwindow.agent.AgentUiStateNotifier
import com.amrai.toolwindow.agent.TokenUsageEvent
import com.amrai.toolwindow.agent.TokenUsageListener
import java.util.Locale

/** Compact "cache: 12k read / 3k write" indicator for the active agent session. */
class AgentCacheUsageToolbarLabel(
    project: Project,
    private val sessionProvider: () -> AgentSession?,
) : JBLabel(), Disposable {

    private val messageBusConnection: MessageBusConnection = project.messageBus.connect(this)
    private var usage: TokenUsageEvent? = null

    init {
        isOpaque = false
        font = JBFont.small()
        border = JBUI.Borders.empty(0, 6, 0, 6)
        messageBusConnection.subscribe(
            TokenUsageListener.TOKEN_USAGE_TOPIC,
            object : TokenUsageListener {
                override fun onTokenUsageChanged(event: TokenUsageEvent) {
                    if (event.sessionId != sessionProvider()?.sessionId) return
                    usage = event
                    updateDisplay()
                }
            }
        )
        messageBusConnection.subscribe(
            AgentUiStateNotifier.AGENT_UI_STATE_TOPIC,
            object : AgentUiStateNotifier {
                override fun activeSessionChanged() = updateDisplay()

                override fun sessionRuntimeChanged(sessionId: String) = updateDisplay()
            }
        )
        updateDisplay()
    }

    private fun updateDisplay() {
        ApplicationManager.getApplication().invokeLater {
            val current = usage?.takeIf { it.sessionId == sessionProvider()?.sessionId }
            val read = current?.cacheReadTokens ?: current?.cachedInputTokens
            val write = current?.cacheCreationTokens
            if (current == null || (read == null && write == null)) {
                text = null
                toolTipText = null
                isVisible = false
                return@invokeLater
            }

            text = buildString {
                append("cache: ")
                read?.let { append(formatTokenCount(it)).append(" read") }
                if (read != null && write != null) append(" / ")
                write?.let { append(formatTokenCount(it)).append(" write") }
            }
            toolTipText = buildString {
                append("<html><body>Prompt cache tokens")
                read?.let { append("<br>Read: ").append(formatTokenCount(it)) }
                write?.let { append("<br>Write: ").append(formatTokenCount(it)) }
                append("</body></html>")
            }
            isVisible = true
        }
    }

    private fun formatTokenCount(value: Long): String {
        if (value < 1000) return value.toString()
        val thousands = value / 1000.0
        return if (thousands == thousands.toLong().toDouble()) {
            "${thousands.toLong()}k"
        } else {
            String.format(Locale.US, "%.1fk", thousands)
        }
    }

    override fun dispose() {
    }
}
