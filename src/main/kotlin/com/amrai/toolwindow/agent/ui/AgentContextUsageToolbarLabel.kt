package com.amrai.toolwindow.agent.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.messages.MessageBusConnection
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.amrai.toolwindow.agent.AgentSession
import com.amrai.toolwindow.agent.AgentUiStateNotifier
import com.amrai.toolwindow.agent.TokenUsageEvent
import com.amrai.toolwindow.agent.TokenUsageListener
import java.util.Locale

/** Compact "context 62% (79k/128k)" indicator for the active agent session. */
class AgentContextUsageToolbarLabel(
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
                    if (event.sizeTokens == null) return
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
            val used = current?.totalTokens
            val limit = current?.sizeTokens
            if (current == null || used == null || limit == null || limit <= 0) {
                text = null
                toolTipText = null
                isVisible = false
                return@invokeLater
            }

            val percent = (used * 100 / limit).toInt()
            text = "context $percent% (${formatTokenCount(used)}/${formatTokenCount(limit)})"
            toolTipText = "<html><body>Context window: $used / $limit tokens</body></html>"
            foreground = if (percent > 90) JBColor.RED else UIUtil.getLabelForeground()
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
