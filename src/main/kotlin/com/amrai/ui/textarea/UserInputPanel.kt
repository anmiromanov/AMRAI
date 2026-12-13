package com.amrai.ui.textarea

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.application.runInEdt
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.SelectionModel
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.observable.properties.AtomicBooleanProperty
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.IconUtil
import com.intellij.util.ui.AsyncProcessIcon
import com.intellij.util.ui.JBUI
import ai.koog.prompt.llm.LLMCapability
import com.intellij.util.ui.components.BorderLayoutPanel
import com.amrai.CodeGPTBundle
import com.amrai.Icons
import com.amrai.agent.PromptEnhancer
import com.amrai.settings.ProxyAISettingsService
import com.amrai.settings.configuration.ChatMode
import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.service.FeatureType
import com.amrai.settings.models.ModelSettings
import com.amrai.settings.service.ServiceType
import com.amrai.toolwindow.chat.ui.textarea.ModelComboBoxAction
import com.amrai.toolwindow.chat.ui.textarea.TotalTokensPanel
import com.amrai.ui.IconActionButton
import com.amrai.ui.OverlayUtil
import com.amrai.ui.components.BadgeChip
import com.amrai.ui.components.InlineEditChips
import com.amrai.ui.components.ReasoningEffortComboBoxAction
import com.amrai.ui.components.TokenUsageCounterPanel
import com.amrai.ui.dnd.FileDragAndDrop
import com.amrai.ui.textarea.header.UserInputHeaderPanel
import com.amrai.ui.textarea.header.tag.*
import com.amrai.ui.textarea.lookup.LookupActionItem
import com.amrai.util.EditorUtil
import com.amrai.util.coroutines.DisposableCoroutineScope
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Area
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.util.*
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

class UserInputPanel @JvmOverloads constructor(
    private val project: Project,
    private val totalTokensPanel: TotalTokensPanel,
    private val parentDisposable: Disposable,
    private val featureType: FeatureType,
    val tagManager: TagManager,
    private val onSubmit: (String) -> Unit,
    private val onStop: () -> Unit,
    withRemovableSelectedEditorTag: Boolean = true,
    private val onAcceptAll: (() -> Unit)? = null,
    private val onRejectAll: (() -> Unit)? = null,
    onApply: (() -> Unit)? = null,
    getMarkdownContent: (() -> String)? = null,
    private val agentTokenCounterPanel: JComponent? = null,
    private val agentTokenCounterVisibilityProvider: (() -> Boolean)? = null,
    private val sessionIdProvider: (() -> String?)? = null,
    private val conversationIdProvider: (() -> UUID?)? = null,
    private val onStartSessionTimeline: (() -> Unit)? = null,
    private val modelSelectorComponentFactory: ((UserInputPanel) -> JComponent)? = null,
    private val reasoningEffortComponentFactory: ((UserInputPanel) -> JComponent)? = null,
    private val secondaryFooterComponentFactory: ((UserInputPanel) -> JComponent)? = null,
    private val secondaryFooterComponentVisibilityProvider: (() -> Boolean)? = null,
    private val planModeComponentFactory: ((UserInputPanel) -> JComponent)? = null,
    private val promptEnhancerVisibilityProvider: (() -> Boolean)? = null,
    private val sessionTimelineVisibilityProvider: (() -> Boolean)? = null,
) : BorderLayoutPanel() {

    companion object {
        private const val CORNER_RADIUS = 16
    }

    private val quickQuestionCheckbox =
        JBCheckBox(CodeGPTBundle.get("userInput.quickQuestion"), true).apply {
            isOpaque = false
        }
    private val editModeCheckbox = JBCheckBox("Edit mode", false).apply {
        isOpaque = false
        border = JBUI.Borders.emptyLeft(6)
        addActionListener { setChatMode(if (isSelected) ChatMode.EDIT else ChatMode.ASK) }
    }
    private var chatMode: ChatMode = ChatMode.ASK
    private val disposableCoroutineScope = DisposableCoroutineScope()
    private val promptTextField =
        PromptTextField(
            project = project,
            tagManager = tagManager,
            onTextChanged = ::updateUserTokens,
            onBackSpace = ::handleBackSpace,
            onLookupAdded = ::handleLookupAdded,
            onLookupSearchLoadingChanged = ::setLookupSearchVisible,
            onSubmit = ::handleSubmit,
            onFilesDropped = { files ->
                includeFiles(files.toMutableList())
            },
            featureType = featureType,
        )
    private val userInputHeaderPanel =
        UserInputHeaderPanel(
            project,
            tagManager,
            totalTokensPanel,
            promptTextField,
            withRemovableSelectedEditorTag,
            onApply,
            getMarkdownContent,
            featureType,
            ::schedulePreferredSizeUpdate
        )

    private var footerPanelRef: JPanel? = null
    private var modelSelectorComponentRef: JComponent? = null
    private var reasoningEffortComponentRef: JComponent? = null
    private var secondaryFooterComponentRef: JComponent? = null
    private var secondaryFooterSeparatorRef: JComponent? = null
    private val tokenUsageCounterPanel = agentTokenCounterPanel as? TokenUsageCounterPanel

    private val applyChip =
        onApply?.let { BadgeChip(CodeGPTBundle.get("shared.apply"), InlineEditChips.GREEN, it) }
            ?.apply {
                isVisible = false
            }
    private val acceptChip =
        InlineEditChips.acceptAll { onAcceptAll?.invoke() }.apply { isVisible = false }
    private val rejectChip =
        InlineEditChips.rejectAll { onRejectAll?.invoke() }.apply { isVisible = false }
    private var inlineEditControls: List<JComponent> = listOf(acceptChip, rejectChip)

    private val lookupSearchIcon = AsyncProcessIcon("lookup-search").apply {
        isVisible = false
        toolTipText = "Searching..."
    }
    private val lookupSearchPanel =
        JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            add(lookupSearchIcon)
            val iconSize = lookupSearchIcon.preferredSize
            minimumSize = iconSize
            preferredSize = iconSize
            maximumSize = iconSize
            toolTipText = "Searching..."
            isVisible = true
        }
    private val thinkingIcon = AsyncProcessIcon("inline-edit-thinking").apply { isVisible = false }
    private val thinkingLabel = JLabel(CodeGPTBundle.get("shared.thinking")).apply {
        foreground = service<EditorColorsManager>().globalScheme.defaultForeground
        isVisible = false
    }
    private val thinkingPanel =
        JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
            isOpaque = false
            add(thinkingIcon)
            add(thinkingLabel)
            isVisible = false
        }

    private val submitButton = IconActionButton(
        object : AnAction(
            CodeGPTBundle.get("smartTextPane.submitButton.title"),
            CodeGPTBundle.get("smartTextPane.submitButton.description"),
            IconUtil.scale(Icons.Send, null, 0.85f)
        ) {
            override fun actionPerformed(e: AnActionEvent) {
                handleSubmit(promptTextField.getExpandedText())
            }
        },
        "SUBMIT"
    ).apply {
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }
    private val stopButton = IconActionButton(
        object : AnAction(
            CodeGPTBundle.get("smartTextPane.stopButton.title"),
            CodeGPTBundle.get("smartTextPane.stopButton.description"),
            AllIcons.Actions.Suspend
        ) {
            override fun actionPerformed(e: AnActionEvent) {
                onStop()
            }
        },
        "STOP"
    ).apply {
        isEnabled = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }
    private val promptEnhancer = if (featureType == FeatureType.AGENT) {
        PromptEnhancer(project)
    } else {
        null
    }
    private val promptEnhancerButton = if (featureType == FeatureType.AGENT) {
        IconActionButton(
            object : AnAction(
                CodeGPTBundle.get("smartTextPane.promptEnhancer.title"),
                CodeGPTBundle.get("smartTextPane.promptEnhancer.description"),
                IconUtil.scale(Icons.Sparkle, null, 0.85f)
            ) {
                override fun actionPerformed(e: AnActionEvent) {
                    handlePromptEnhancer()
                }
            },
            "PROMPT_ENHANCER"
        ).apply {
            isEnabled = false
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
    } else {
        null
    }
    private val sessionTimelineButton = if (featureType == FeatureType.AGENT) {
        IconActionButton(
            object : AnAction(
                "Timeline",
                "Choose a timeline point from this session",
                AllIcons.Vcs.History
            ) {
                override fun actionPerformed(e: AnActionEvent) {
                    onStartSessionTimeline?.invoke()
                }
            },
            "SESSION_TIMELINE"
        ).apply {
            isVisible = onStartSessionTimeline != null
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
    } else {
        null
    }
    private val sessionTimelineSeparator = if (featureType == FeatureType.AGENT) {
        createActionSeparator()
    } else {
        null
    }
    private val imageActionSupported = AtomicBooleanProperty(isImageActionSupported())

    private var separatorRef: JPanel? = null
    private var isPromptEnhancing: Boolean = false

    val text: String
        get() = promptTextField.text

    fun isQuickQuestionEnabled(): Boolean = quickQuestionCheckbox.isSelected
    fun getChatMode(): ChatMode = chatMode
    fun setChatMode(mode: ChatMode) {
        chatMode = mode
        editModeCheckbox.isSelected = mode == ChatMode.EDIT
    }

    init {
        setupDisposables(parentDisposable)
        setupLayout(featureType)
        if (featureType == FeatureType.CHAT) {
            setChatMode(
                if (ConfigurationSettings.getState().chatCompletionSettings.chatEditModeByDefault) {
                    ChatMode.EDIT
                } else {
                    ChatMode.ASK
                }
            )
        }
        bindTokenCounterToInputTokens()
        addSelectedEditorContent()
        if (featureType == FeatureType.INLINE_EDIT) {
            setupTextChangeListener()
        }
        FileDragAndDrop.install(this) { files ->
            includeFiles(files.toMutableList())
        }
    }

    private fun setupDisposables(parentDisposable: Disposable) {
        Disposer.register(parentDisposable, disposableCoroutineScope)
        Disposer.register(parentDisposable, promptTextField)
    }

    private fun setupLayout(featureType: FeatureType) {
        background = service<EditorColorsManager>().globalScheme.defaultBackground
        isFocusable = true
        cursor = Cursor.getDefaultCursor()

        addToTop(userInputHeaderPanel)
        addToCenter(promptTextField)
        addToBottom(createToolbarSeparator().also { separatorRef = it })
        addToBottom(createFooterPanel(featureType).also { footerPanelRef = it })

        promptTextField.addPropertyChangeListener("preferredSize") { _ ->
            schedulePreferredSizeUpdate()
        }

        schedulePreferredSizeUpdate()

        if (featureType == FeatureType.INLINE_EDIT) {
            invokeLater { updatePreferredSizeFromChildren() }
            minimumSize = Dimension(JBUI.scale(600), JBUI.scale(80))

            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent?) {
                    promptTextField.requestFocusInWindow()
                }
            })
        }
    }

    private fun setupTextChangeListener() {
        userInputHeaderPanel.addPropertyChangeListener("preferredSize") { _ ->
            schedulePreferredSizeUpdate()
        }
        footerPanelRef?.addPropertyChangeListener("preferredSize") { _ ->
            schedulePreferredSizeUpdate()
        }
    }

    private fun schedulePreferredSizeUpdate() {
        invokeLater {
            if (!Disposer.isDisposed(parentDisposable)) {
                updatePreferredSizeFromChildren()
            }
        }
    }

    private fun bindTokenCounterToInputTokens() {
        val tokenCounter = tokenUsageCounterPanel ?: return
        totalTokensPanel.addTotalTokensListener { total ->
            tokenCounter.updateFromTotalTokens(total.toLong())
        }
    }

    private fun addSelectedEditorContent() {
        runInEdt {
            EditorUtil.getSelectedEditor(project)?.let { editor ->
                if (EditorUtil.hasSelection(editor)) {
                    editor.virtualFile?.let { virtualFile ->
                        addTag(EditorSelectionTagDetails(virtualFile, editor.selectionModel))
                    }
                }
            }
        }
    }

    fun getSelectedTags(): List<TagDetails> {
        return userInputHeaderPanel.getSelectedTags()
    }

    fun getConversationId(): UUID? = conversationIdProvider?.invoke()

    fun setSubmitEnabled(enabled: Boolean) {
        submitButton.isEnabled = enabled
    }

    fun setStopEnabled(enabled: Boolean) {
        stopButton.isEnabled = enabled
    }

    fun addSelection(editorFile: VirtualFile, selectionModel: SelectionModel) {
        addTag(SelectionTagDetails(editorFile, selectionModel))
        promptTextField.requestFocusInWindow()
        selectionModel.removeSelection()
    }

    fun addCommitReferences(gitCommits: List<GitCommitTagDetails>) {
        runInEdt {
            setCommitPromptIfEmpty(gitCommits)
            addCommitTags(gitCommits)
            focusOnPromptEnd()
        }
    }

    private fun setCommitPromptIfEmpty(gitCommits: List<GitCommitTagDetails>) {
        if (promptTextField.text.isEmpty()) {
            promptTextField.text = buildCommitPrompt(gitCommits)
        }
    }

    private fun buildCommitPrompt(gitCommits: List<GitCommitTagDetails>): String {
        return if (gitCommits.size == 1) {
            "Explain the commit `${gitCommits[0].commitHash.take(7)}`"
        } else {
            "Explain the commits ${
                gitCommits.joinToString(", ") { "`${it.commitHash.take(7)}`" }
            }"
        }
    }

    private fun addCommitTags(gitCommits: List<GitCommitTagDetails>) {
        gitCommits.forEach { addTag(it) }
    }

    private fun focusOnPromptEnd() {
        promptTextField.requestFocusInWindow()
        promptTextField.editor?.caretModel?.moveToOffset(promptTextField.text.length)
    }

    fun addTag(tagDetails: TagDetails) {
        userInputHeaderPanel.addTag(tagDetails)
        removeTrailingAtSymbol()
    }

    private fun removeTrailingAtSymbol() {
        val text = promptTextField.text
        if (text.endsWith('@')) {
            promptTextField.text = text.dropLast(1)
        }
    }

    fun includeFiles(referencedFiles: MutableList<VirtualFile>) {
        val settingsService = project.service<ProxyAISettingsService>()
        referencedFiles.forEach { vf ->
            if (!settingsService.isVirtualFileVisible(vf)) {
                return@forEach
            }
            if (vf.isDirectory) {
                userInputHeaderPanel.addTag(FolderTagDetails(vf))
            } else {
                userInputHeaderPanel.addTag(FileTagDetails(vf))
            }
        }
    }

    override fun requestFocus() {
        invokeLater {
            promptTextField.requestFocusInWindow()
        }
    }

    override fun requestFocusInWindow(): Boolean {
        return promptTextField.requestFocusInWindow()
    }

    fun setTextAndFocus(text: String) {
        promptTextField.setTextAndFocus(text)
    }

    fun clearText() {
        promptTextField.clear()
    }

    override fun isFocusable(): Boolean = true

    fun getPreferredFocusedComponent(): JComponent = promptTextField

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            setupGraphics(g2)
            drawRoundedBackground(g2)
            super.paintComponent(g2)
        } finally {
            g2.dispose()
        }
    }

    private fun setupGraphics(g2: Graphics2D) {
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    }

    private fun drawRoundedBackground(g2: Graphics2D) {
        val area = createRoundedArea()
        g2.clip = area
        g2.color = background
        g2.fill(area)
    }

    private fun createRoundedArea(): Area {
        val bounds = Rectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat())
        val roundedRect = RoundRectangle2D.Float(
            0f, 0f, width.toFloat(), height.toFloat(),
            CORNER_RADIUS.toFloat(), CORNER_RADIUS.toFloat()
        )
        val area = Area(bounds)
        area.intersect(Area(roundedRect))
        return area
    }

    override fun paintBorder(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            setupGraphics(g2)
            drawRoundedBorder(g2)
        } finally {
            g2.dispose()
        }
    }

    private fun drawRoundedBorder(g2: Graphics2D) {
        g2.color = JBUI.CurrentTheme.Focus.defaultButtonColor()
        if (promptTextField.isFocusOwner || dragActive) {
            g2.stroke = BasicStroke(1.5F)
        }
        g2.drawRoundRect(0, 0, width - 1, height - 1, CORNER_RADIUS, CORNER_RADIUS)
    }

    private var dragActive: Boolean = false

    fun setDragActive(active: Boolean) {
        dragActive = active
        repaint()
    }

    override fun getInsets(): Insets = JBUI.insets(4)

    private fun handleSubmit(text: String) {
        if (text.isNotEmpty() && submitButton.isEnabled) {
            onSubmit(text)
            promptTextField.clear()
        }
    }

    private fun updateUserTokens(text: String) {
        val expanded = promptTextField.getExpandedText()
        totalTokensPanel.updateUserPromptTokens(expanded)
        updatePromptEnhancerState(expanded)
    }

    private fun handleBackSpace() {
        if (text.isEmpty()) {
            userInputHeaderPanel.getLastTag()?.let { last ->
                if (last.isRemovable) {
                    tagManager.remove(last)
                }
            }
        }
    }

    private fun handleLookupAdded(item: LookupActionItem) {
        item.execute(project, this)
    }

    private fun handlePromptEnhancer() {
        val enhancer = promptEnhancer ?: return
        val sourceText = promptTextField.getExpandedText().trim()
        if (sourceText.isBlank() || isPromptEnhancing) return
        val tags = getSelectedTags()
        val sessionId = sessionIdProvider?.invoke()

        isPromptEnhancing = true
        promptEnhancerButton?.isEnabled = false
        setThinkingVisible(true, CodeGPTBundle.get("promptEnhancer.thinking"))

        ApplicationManager.getApplication().executeOnPooledThread {
            runCatching { enhancer.enhancePrompt(sourceText, tags, sessionId) }
                .onSuccess { result ->
                    runInEdt {
                        if (Disposer.isDisposed(parentDisposable)) return@runInEdt
                        if (promptTextField.getExpandedText().trim() == sourceText) {
                            promptTextField.text = result.prompt
                        }
                        finishPromptEnhancement()
                    }
                }
                .onFailure { ex ->
                    runInEdt {
                        if (Disposer.isDisposed(parentDisposable)) return@runInEdt
                        finishPromptEnhancement()
                        OverlayUtil.showNotification(
                            ex.message ?: CodeGPTBundle.get("error.promptEnhancerFailed"),
                            NotificationType.ERROR
                        )
                    }
                }
        }
    }

    private fun finishPromptEnhancement() {
        isPromptEnhancing = false
        setThinkingVisible(false)
        updatePromptEnhancerState(promptTextField.getExpandedText())
    }

    private fun updatePromptEnhancerState(text: String) {
        promptEnhancerButton?.isEnabled = !isPromptEnhancing && text.isNotBlank()
    }

    private fun createToolbarSeparator(): JPanel = createSeparator()

    private fun createActionSeparator(height: Int = 16): JPanel = createSeparator(height)

    private fun createSeparator(height: Int = 16): JPanel {
        val scaledHeight = JBUI.scale(height)
        return JPanel().apply {
            isOpaque = true
            background = JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()
            preferredSize = Dimension(1, scaledHeight)
            minimumSize = Dimension(1, scaledHeight)
            maximumSize = Dimension(1, scaledHeight)
        }
    }

    private fun createFooterPanel(featureType: FeatureType): JPanel {
        val modelSettings = ModelSettings.getInstance()
        val modelComboBox = modelSelectorComponentFactory?.invoke(this) ?: run {
            val currentService = modelSettings.getServiceForFeature(featureType)
            val availableProviders = modelSettings.getAvailableProviders(featureType)
            ModelComboBoxAction(
                { imageActionSupported.set(isImageActionSupported()) },
                currentService,
                availableProviders,
                true,
                featureType
            ).createCustomComponent(ActionPlaces.UNKNOWN)
        }.apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
        modelSelectorComponentRef = modelComboBox
        val reasoningEffortComponent = reasoningEffortComponentFactory?.invoke(this)
            ?: if (featureType == FeatureType.CHAT) {
                ReasoningEffortComboBoxAction(FeatureType.CHAT, parentDisposable)
                    .createCustomComponent()
            } else {
                null
            }
        reasoningEffortComponentRef = reasoningEffortComponent
        modelComboBox.minimumSize = Dimension(JBUI.scale(60), modelComboBox.minimumSize.height)
        reasoningEffortComponent?.minimumSize =
            Dimension(JBUI.scale(50), reasoningEffortComponent.minimumSize.height)
        val secondaryFooterComponent = secondaryFooterComponentFactory?.invoke(this)?.apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
        val secondaryFooterSeparator = if (secondaryFooterComponent != null) {
            createActionSeparator()
        } else {
            null
        }
        secondaryFooterComponentRef = secondaryFooterComponent
        secondaryFooterSeparatorRef = secondaryFooterSeparator
        val planModeComponent = planModeComponentFactory?.invoke(this)?.apply {
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        }
        val planModeSeparator = if (planModeComponent != null) createActionSeparator() else null
        val isSecondaryFooterVisible = secondaryFooterComponentVisibilityProvider?.invoke() ?: true
        secondaryFooterComponent?.isVisible = isSecondaryFooterVisible
        secondaryFooterSeparator?.isVisible = isSecondaryFooterVisible
        agentTokenCounterPanel?.isVisible = agentTokenCounterVisibilityProvider?.invoke() ?: true
        promptEnhancerButton?.isVisible = promptEnhancerVisibilityProvider?.invoke() ?: true
        val isSessionTimelineVisible = sessionTimelineVisibilityProvider?.invoke()
            ?: (onStartSessionTimeline != null)
        sessionTimelineButton?.isVisible = isSessionTimelineVisible
        sessionTimelineSeparator?.isVisible = isSessionTimelineVisible

        val leftControls = mutableListOf<JComponent>(modelComboBox)
        reasoningEffortComponent?.let(leftControls::add)
        secondaryFooterComponent?.let { component ->
            secondaryFooterSeparator?.let(leftControls::add)
            leftControls += component
        }
        planModeComponent?.let { component ->
            planModeSeparator?.let(leftControls::add)
            leftControls += component
        }

        val infoControls = mutableListOf<JComponent>()
        if (featureType == FeatureType.AGENT) {
            infoControls += lookupSearchPanel
            infoControls += thinkingPanel
        } else {
            leftControls += lookupSearchPanel
            leftControls += thinkingPanel
            leftControls += acceptChip
            leftControls += rejectChip
            if (featureType == FeatureType.CHAT) {
                leftControls += createActionSeparator()
                leftControls += editModeCheckbox
            }
            if (featureType == FeatureType.INLINE_EDIT) {
                leftControls += quickQuestionCheckbox
            }
        }

        val actionControls = mutableListOf<JComponent>()
        if (featureType != FeatureType.AGENT) {
            applyChip?.let(actionControls::add)
        }
        promptEnhancerButton?.let(actionControls::add)
        if (sessionTimelineButton != null && sessionTimelineSeparator != null) {
            actionControls += sessionTimelineButton
            actionControls += sessionTimelineSeparator
        }
        actionControls += submitButton
        actionControls += stopButton

        // BorderLayout keeps the action group pinned to the right edge and shrinks the model group
        // instead of pushing the buttons out of the panel when the tool window gets narrow.
        return BorderLayoutPanel().apply {
            isOpaque = false
            addToTop(
                footerRow(
                    flowGroup(leftControls),
                    infoControls.takeIf { it.isNotEmpty() }?.let(::flowGroup)
                )
            )
            addToBottom(
                footerRow(
                    // Usage stats live on the bottom row, pinned to the left edge.
                    agentTokenCounterPanel?.let { flowGroup(listOf(it)) },
                    flowGroup(actionControls)
                ).apply {
                    border = JBUI.Borders.emptyTop(JBUI.scale(4))
                }
            )
        }
    }

    private fun footerRow(left: JComponent?, right: JComponent?): JPanel =
        BorderLayoutPanel().apply {
            isOpaque = false
            left?.let { addToLeft(it) }
            right?.let { addToRight(it) }
        }

    private fun flowGroup(components: List<JComponent>): JPanel =
        JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
            isOpaque = false
            components.forEach { add(it) }
        }

    private fun setLookupSearchVisible(visible: Boolean) {
        lookupSearchIcon.isVisible = visible
        revalidate()
        repaint()
    }

    fun setInlineEditControlsVisible(visible: Boolean) {
        inlineEditControls.forEach { it.isVisible = visible }
        revalidate()
        repaint()
        schedulePreferredSizeUpdate()
    }

    fun setThinkingVisible(visible: Boolean, text: String = CodeGPTBundle.get("shared.thinking")) {
        thinkingLabel.text = text
        thinkingIcon.isVisible = visible
        thinkingLabel.isVisible = visible
        thinkingPanel.isVisible = visible
        revalidate()
        repaint()
        schedulePreferredSizeUpdate()
    }

    private fun isImageActionSupported(): Boolean {
        val currentModel = ModelSettings.getInstance().getModelForFeature(featureType)
        val currentService =
            ModelSettings.getInstance().getServiceForFeature(featureType)

        return when (currentService) {
            ServiceType.CUSTOM_OPENAI,
            ServiceType.ANTHROPIC,
            ServiceType.GOOGLE,
            ServiceType.OPENAI,
            ServiceType.OLLAMA -> true

            ServiceType.PROXYAI -> isCodeGPTModelSupported(currentModel)
            ServiceType.DEEPSEEK -> isDeepSeekVisionSupported(currentModel)
            else -> false
        }
    }

    private fun isDeepSeekVisionSupported(modelCode: String): Boolean {
        val model = ModelSettings.getInstance().findModel(ServiceType.DEEPSEEK, modelCode)
        return model?.llmModel?.capabilities?.any { it is LLMCapability.Vision.Image } == true
    }

    private fun isCodeGPTModelSupported(modelCode: String): Boolean {
        val model = ModelSettings.getInstance().findModel(ServiceType.PROXYAI, modelCode)
        return model?.llmModel?.capabilities?.any { it is LLMCapability.Vision.Image } == true
    }

    fun refreshModelDependentState() {
        imageActionSupported.set(isImageActionSupported())
        agentTokenCounterPanel?.isVisible = agentTokenCounterVisibilityProvider?.invoke() ?: true
        val isSecondaryFooterVisible = secondaryFooterComponentVisibilityProvider?.invoke() ?: true
        secondaryFooterComponentRef?.isVisible = isSecondaryFooterVisible
        secondaryFooterSeparatorRef?.isVisible = isSecondaryFooterVisible
        promptEnhancerButton?.isVisible = promptEnhancerVisibilityProvider?.invoke() ?: true
        val isSessionTimelineVisible = sessionTimelineVisibilityProvider?.invoke()
            ?: (onStartSessionTimeline != null)
        sessionTimelineButton?.isVisible = isSessionTimelineVisible
        sessionTimelineSeparator?.isVisible = isSessionTimelineVisible
        (modelSelectorComponentRef?.getClientProperty("proxyai.refreshPresentation") as? Runnable)?.run()
        (reasoningEffortComponentRef?.getClientProperty("proxyai.refreshPresentation") as? Runnable)?.run()
        (secondaryFooterComponentRef?.getClientProperty("proxyai.refreshPresentation") as? Runnable)?.run()
        footerPanelRef?.revalidate()
        footerPanelRef?.repaint()
        updatePreferredSizeFromChildren()
    }

    private fun updatePreferredSizeFromChildren() {
        val headerHeight = userInputHeaderPanel.preferredSize?.height ?: 0
        val textFieldHeight = promptTextField.preferredSize?.height ?: 0
        val footerHeight = footerPanelRef?.preferredSize?.height ?: 0
        val desiredHeight =
            headerHeight + textFieldHeight + footerHeight + insets.top + insets.bottom

        val oldSize = preferredSize
        val targetWidth = if (featureType == FeatureType.AGENT) {
            (footerPanelRef?.minimumSize?.width ?: 0).coerceAtLeast(JBUI.scale(200))
        } else {
            JBUI.scale(600)
        }
        val newSize = Dimension(targetWidth, desiredHeight.coerceAtLeast(JBUI.scale(80)))
        if (oldSize != newSize) {
            preferredSize = newSize
            revalidate()
            repaint()
            firePropertyChange("preferredSize", oldSize, newSize)
        }
    }
}
