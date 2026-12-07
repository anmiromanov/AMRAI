package com.amrai.ui.components

import ai.koog.prompt.llm.LLMCapability
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ComboBoxAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopup
import com.amrai.CodeGPTBundle
import com.amrai.agent.clients.isDeepSeekReasonerModel
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.configuration.ConfigurationStateListener
import com.amrai.settings.configuration.ReasoningEffortLevel
import com.amrai.settings.configuration.resolveReasoningEffortLevel
import com.amrai.settings.configuration.supportsExplicitReasoning
import com.amrai.settings.models.ModelSelection
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.service.ModelChangeNotifier
import com.amrai.settings.service.ModelChangeNotifierAdapter
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.ui.ModelListPopups
import java.awt.Color
import javax.swing.JComponent

/**
 * Compact combo box that edits the global reasoning effort right next to the model selector.
 *
 * The control is disabled (with an explanatory tooltip) for models that do not support an explicit
 * reasoning effort, and stays in sync with the settings dialog and other open tabs.
 */
class ReasoningEffortComboBoxAction(
    private val featureType: FeatureType,
    parentDisposable: Disposable,
    private val isAvailable: () -> Boolean = { true },
) : ComboBoxAction() {

    private var comboButton: JComponent? = null

    init {
        isSmallVariant = true
        refreshPresentation()

        val connection = ApplicationManager.getApplication().messageBus.connect(parentDisposable)
        connection.subscribe(
            ConfigurationStateListener.TOPIC,
            ConfigurationStateListener { runOnEdt { refreshPresentation() } }
        )
        connection.subscribe(
            ModelChangeNotifier.getTopic(),
            object : ModelChangeNotifierAdapter() {
                override fun modelChanged(
                    featureType: FeatureType,
                    newModel: String,
                    serviceType: ServiceType
                ) {
                    if (featureType == this@ReasoningEffortComboBoxAction.featureType) {
                        runOnEdt { refreshPresentation() }
                    }
                }
            }
        )
    }

    fun createCustomComponent(place: String = ActionPlaces.UNKNOWN): JComponent {
        val button = createCustomComponent(templatePresentation, place)
        comboButton = button
        return button
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent {
        val button = createComboBoxButton(presentation)
        button.foreground = EditorColorsManager.getInstance().globalScheme.defaultForeground
        button.border = null
        button.putClientProperty("JButton.backgroundColor", Color(0, 0, 0, 0))
        button.putClientProperty("proxyai.refreshPresentation", Runnable { refreshPresentation(button) })
        refreshPresentation(button)
        return button
    }

    override fun createPopupActionGroup(button: JComponent, dataContext: DataContext): DefaultActionGroup {
        return DefaultActionGroup().apply {
            ReasoningEffortLevel.entries.forEach { level ->
                add(object : DumbAwareAction(level.displayName()) {
                    override fun actionPerformed(e: AnActionEvent) {
                        ConfigurationSettings.setReasoningEffort(level)
                        refreshPresentation(comboButton)
                    }

                    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT
                })
            }
        }
    }

    override fun createActionPopup(
        group: DefaultActionGroup,
        context: DataContext,
        disposeCallback: Runnable?
    ): JBPopup = ModelListPopups.createPopup(group, context, disposeCallback)

    override fun update(e: AnActionEvent) {
        val available = isReasoningSupported()
        e.presentation.text = presentationText()
        e.presentation.description = tooltipText(available)
        e.presentation.isEnabled = available
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    private fun refreshPresentation(button: JComponent? = comboButton) {
        val available = isReasoningSupported()
        templatePresentation.text = presentationText()
        templatePresentation.description = tooltipText(available)
        button?.isEnabled = available
        button?.toolTipText = tooltipText(available)
    }

    private fun presentationText(): String =
        CodeGPTBundle.get("reasoningEffort.control.text", currentLevel().compactDisplayName())

    private fun tooltipText(available: Boolean): String =
        CodeGPTBundle.get(
            if (available) {
                "reasoningEffort.control.tooltip"
            } else {
                "reasoningEffort.control.unsupported"
            }
        )

    private fun currentLevel(): ReasoningEffortLevel = resolveReasoningEffortLevel()

    private fun isReasoningSupported(): Boolean {
        if (!isAvailable()) return false
        val selection = runCatching {
            service<ModelSettings>().getModelSelectionForFeature(featureType)
        }.getOrNull()
        return isReasoningEffortSupported(selection)
    }

    private fun runOnEdt(action: () -> Unit) {
        ApplicationManager.getApplication().invokeLater(action)
    }
}

internal fun isReasoningEffortSupported(selection: ModelSelection?): Boolean {
    if (selection == null) return false
    return when (selection.provider) {
        ServiceType.OPENAI -> selection.llmModel.supportsExplicitReasoning()
        ServiceType.CUSTOM_OPENAI ->
            selection.llmModel.supports(LLMCapability.OpenAIEndpoint.Responses) &&
                selection.llmModel.supportsExplicitReasoning()

        ServiceType.DEEPSEEK -> isDeepSeekReasonerModel(selection.modelId)
        else -> false
    }
}
