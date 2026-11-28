package com.amrai.toolwindow.ui

import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import com.amrai.Icons
import com.amrai.credentials.CredentialsStore
import com.amrai.credentials.CredentialsStore.CredentialKey.CodeGptApiKey
import com.amrai.settings.GeneralSettings
import com.amrai.settings.prompts.ChatActionsState
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ServiceType
import com.amrai.settings.service.codegpt.CodeGPTServiceConfigurable
import com.amrai.ui.UIUtil
import com.amrai.ui.UIUtil.createTextPane
import com.amrai.util.ApplicationUtil
import java.awt.BorderLayout
import java.awt.Point
import java.awt.event.ActionListener
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JPanel

class ChatToolWindowLandingPanel(onAction: (LandingPanelAction, Point) -> Unit) : ResponseMessagePanel() {

    init {
        addContent(createContent(onAction))
        // Warm the cache off the EDT; rebuild once it is warmed so the API key hint is accurate
        // instead of keying off a possibly-cold cache.
        CredentialsStore.warmUp(CodeGptApiKey) { refreshContent(onAction) }
    }

    private fun refreshContent(onAction: (LandingPanelAction, Point) -> Unit) {
        addContent(createContent(onAction))
        revalidate()
        repaint()
    }

    private fun createContent(onAction: (LandingPanelAction, Point) -> Unit): JPanel {
        return BorderLayoutPanel().apply {
            add(
                BorderLayoutPanel().apply {
                    isOpaque = false
                    apiKeyPanel()?.let { addToTop(it) }
                    addToCenter(createTextPane(getWelcomeMessage(), false))
                },
                BorderLayout.NORTH
            )
            add(createActionsListPanel(onAction), BorderLayout.CENTER)
            add(createTextPane(getCautionMessage(), false), BorderLayout.SOUTH)
        }
    }

    private fun apiKeyPanel(): JPanel? {
        val provider = ModelSettings.getInstance().getServiceForFeature(FeatureType.CHAT)
        if (provider != ServiceType.PROXYAI || CredentialsStore.getCachedCredential(CodeGptApiKey) != null) {
            return null
        }

        return BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(
                createTextPane(
                    """
                    <html>
                    <p style="margin-top: 4px; margin-bottom: 4px;">
                      It looks like you haven't configured your API key yet. Visit <a href="#OPEN_SETTINGS">AMRAI settings</a> to do so.
                    </p>
                    <p style="margin-top: 4px; margin-bottom: 4px;">
                      Don't have an account? <a href="https://tryproxy.io/signin">Sign up</a> to get started.
                    </p>
                    </html>
                    """.trimIndent(),
                    false
                ) { event ->
                    if (event.eventType == javax.swing.event.HyperlinkEvent.EventType.ACTIVATED &&
                        event.description == "#OPEN_SETTINGS"
                    ) {
                        ShowSettingsUtil.getInstance().showSettingsDialog(
                            ApplicationUtil.findCurrentProject(),
                            CodeGPTServiceConfigurable::class.java
                        )
                    } else {
                        UIUtil.handleHyperlinkClicked(event)
                    }
                }
            )
            border = JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0)
        }
    }

    private fun createActionsListPanel(onAction: (LandingPanelAction, Point) -> Unit): JPanel {
        val listPanel = JPanel()
        listPanel.layout = BoxLayout(listPanel, BoxLayout.PAGE_AXIS)
        listPanel.border = JBUI.Borders.emptyLeft(4)
        listPanel.add(Box.createVerticalStrut(4))
        listPanel.add(createEditorActionLink(LandingPanelAction.EXPLAIN, onAction))
        listPanel.add(Box.createVerticalStrut(4))
        listPanel.add(createEditorActionLink(LandingPanelAction.WRITE_TESTS, onAction))
        listPanel.add(Box.createVerticalStrut(4))
        listPanel.add(createEditorActionLink(LandingPanelAction.FIND_BUGS, onAction))
        listPanel.add(Box.createVerticalStrut(4))
        return listPanel
    }

    private fun createEditorActionLink(
        action: LandingPanelAction,
        onAction: (LandingPanelAction, Point) -> Unit
    ): ActionLink {
        return ActionLink(action.userMessage, ActionListener { event ->
            onAction(action, (event.source as ActionLink).locationOnScreen)
        }).apply {
            icon = Icons.Sparkle
        }
    }

    private fun getWelcomeMessage(): String {
        return """
            <html>
            <p style="margin-top: 4px; margin-bottom: 4px;">
            Hi <strong>${GeneralSettings.getCurrentState().displayName}</strong>, I'm AMRAI! You can ask me anything, but most people request help with their code. Here are a few examples of what you can ask me:
            </p>
            </html>
        """.trimIndent()
    }

    private fun getCautionMessage(): String {
        return """
            <html>
            <p style="margin-top: 4px; margin-bottom: 4px;">
            I can sometimes make mistakes, so please double-check anything critical.
            </p>
            </html>
        """.trimIndent()
    }
}

enum class LandingPanelAction(
    val label: String,
    val userMessage: String,
    val prompt: String
) {
    FIND_BUGS(
        "Find Bugs",
        "Find bugs in this code",
        ChatActionsState.DEFAULT_FIND_BUGS_PROMPT
    ),
    WRITE_TESTS(
        "Write Tests",
        "Write unit tests for this code",
        ChatActionsState.DEFAULT_WRITE_TESTS_PROMPT
    ),
    EXPLAIN(
        "Explain",
        "Explain the selected code",
        ChatActionsState.DEFAULT_EXPLAIN_PROMPT
    )
}
