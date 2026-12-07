package com.amrai.toolwindow.history

import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import com.amrai.CodeGPTBundle
import com.amrai.conversations.Conversation
import java.awt.BorderLayout
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.util.*
import javax.swing.BoxLayout
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

class ChatHistoryListPanel : BorderLayoutPanel() {

    companion object {
        private const val PAGE_SIZE = 40
        private const val LOAD_MORE_THRESHOLD_PX = 120
    }

    private val itemsPanel = JPanel()
    private var scrollPane = JBScrollPane(itemsPanel)
    private var conversations = listOf<Conversation>()
    private var selectedConversation: Conversation? = null
    private var onConversationSelected: ((Conversation?) -> Unit)? = null
    private var onConversationDoubleClicked: ((Conversation) -> Unit)? = null
    private var onConversationDeleted: ((Conversation) -> Unit)? = null
    private val conversationPanels = mutableMapOf<UUID, ChatHistoryItemPanel>()
    private var renderedCount = 0

    init {
        setupItemsPanel()
        setupScrollPane()
        setupKeyboardSupport()
        addComponentListener(object : ComponentAdapter() {
            override fun componentShown(e: ComponentEvent?) {
                ensurePageForScroll()
            }

            override fun componentResized(e: ComponentEvent?) {
                ensurePageForScroll()
            }
        })
    }

    fun setConversations(newConversations: List<Conversation>) {
        val previousSelection = selectedConversation
        conversations = newConversations
        rebuildItems()

        previousSelection?.let { selected ->
            conversations.find { it.id == selected.id }?.let { setSelectedConversation(it) }
        }

        selectedConversation?.let { selected ->
            val index = conversations.indexOfFirst { it.id == selected.id }
            if (index >= 0) {
                ensureRendered(index + 1)
                conversationPanels[selected.id]?.setSelected(true)
            }
        }
    }

    fun setSelectedConversation(conversation: Conversation?) {
        if (selectedConversation != conversation) {
            selectedConversation?.let { prev ->
                conversationPanels[prev.id]?.setSelected(false)
            }

            selectedConversation = conversation

            conversation?.let { conv ->
                val index = conversations.indexOfFirst { it.id == conv.id }
                if (index >= 0) {
                    ensureRendered(index + 1)
                }
                conversationPanels[conv.id]?.setSelected(true)
            }

            onConversationSelected?.invoke(conversation)
        }
    }

    fun setOnConversationSelected(callback: (Conversation?) -> Unit) {
        onConversationSelected = callback
    }

    fun setOnConversationDoubleClicked(callback: (Conversation) -> Unit) {
        onConversationDoubleClicked = callback
    }

    fun setOnConversationDeleted(callback: (Conversation) -> Unit) {
        onConversationDeleted = callback
    }

    private fun setupItemsPanel() {
        itemsPanel.layout = BoxLayout(itemsPanel, BoxLayout.Y_AXIS)
        itemsPanel.background = UIUtil.getListBackground()
    }

    private fun setupScrollPane() {
        scrollPane.apply {
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
            border = null
            viewportBorder = null
            background = UIUtil.getListBackground()
        }
        scrollPane.verticalScrollBar.addAdjustmentListener { event ->
            if (!event.valueIsAdjusting) {
                ensurePageForScroll()
            }
        }
        addToCenter(scrollPane)
    }

    private fun setupKeyboardSupport() {
        isFocusable = true
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_UP -> selectPrevious()
                    KeyEvent.VK_DOWN -> selectNext()
                    KeyEvent.VK_ENTER -> selectedConversation?.let {
                        onConversationDoubleClicked?.invoke(
                            it
                        )
                    }

                    KeyEvent.VK_DELETE, KeyEvent.VK_BACK_SPACE -> {
                        selectedConversation?.let { onConversationDeleted?.invoke(it) }
                    }
                }
            }
        })
    }

    private fun selectPrevious() {
        val currentIndex = selectedConversation?.let { conversations.indexOf(it) } ?: 0
        if (currentIndex > 0) {
            setSelectedConversation(conversations[currentIndex - 1])
            scrollToSelected()
        }
    }

    private fun selectNext() {
        val currentIndex = selectedConversation?.let { conversations.indexOf(it) } ?: -1
        if (currentIndex < conversations.size - 1) {
            setSelectedConversation(conversations[currentIndex + 1])
            scrollToSelected()
        }
    }

    private fun scrollToSelected() {
        selectedConversation?.let { selected ->
            val index = conversations.indexOf(selected)
            if (index >= 0 && index < itemsPanel.componentCount) {
                val component = itemsPanel.getComponent(index)
                scrollPane.viewport.scrollRectToVisible(
                    Rectangle(0, component.y, component.width, component.height)
                )
            }
        }
    }

    private fun rebuildItems() {
        itemsPanel.removeAll()
        conversationPanels.clear()
        renderedCount = 0

        if (conversations.isEmpty()) {
            addEmptyState()
        } else {
            itemsPanel.layout = BoxLayout(itemsPanel, BoxLayout.Y_AXIS)
            appendNextPage()
        }

        itemsPanel.revalidate()
        itemsPanel.repaint()
    }

    private fun appendNextPage() {
        if (renderedCount >= conversations.size) {
            return
        }

        val endIndex = (renderedCount + PAGE_SIZE).coerceAtMost(conversations.size)
        for (index in renderedCount until endIndex) {
            addConversationItem(conversations[index])
        }
        renderedCount = endIndex

        itemsPanel.revalidate()
        itemsPanel.repaint()
        SwingUtilities.invokeLater { ensurePageForScroll() }
    }

    private fun ensureRendered(minimumCount: Int) {
        while (renderedCount < conversations.size && renderedCount < minimumCount) {
            appendNextPage()
        }
    }

    private fun ensurePageForScroll() {
        if (renderedCount >= conversations.size) {
            return
        }
        if (scrollPane.viewport.extentSize.height <= 0) {
            return
        }
        val scrollbar = scrollPane.verticalScrollBar
        val distanceToBottom = scrollbar.maximum - (scrollbar.value + scrollbar.visibleAmount)
        if (distanceToBottom <= LOAD_MORE_THRESHOLD_PX) {
            appendNextPage()
        }
    }

    private fun addEmptyState() {
        val emptyPanel = panel {
            row {
                label(CodeGPTBundle.get("conversation.emptyState"))
                    .applyToComponent {
                        font = JBFont.regular().deriveFont(14f)
                        foreground = UIUtil.getInactiveTextColor()
                    }
            }
        }.apply {
            border = JBUI.Borders.empty(40)
            isOpaque = false
        }

        itemsPanel.layout = BorderLayout()
        itemsPanel.add(emptyPanel, BorderLayout.CENTER)
    }

    private fun addConversationItem(conversation: Conversation) {
        val isCurrentlySelected = selectedConversation?.id == conversation.id
        val itemPanel = ChatHistoryItemPanel(
            conversation = conversation,
            onClicked = {
                setSelectedConversation(conversation)
                onConversationDoubleClicked?.invoke(conversation)
            },
            onDoubleClicked = { onConversationDoubleClicked?.invoke(conversation) },
            onDeleteClicked = { onConversationDeleted?.invoke(conversation) },
            isSelected = isCurrentlySelected
        )

        itemPanel.alignmentX = LEFT_ALIGNMENT
        itemPanel.maximumSize =
            java.awt.Dimension(Integer.MAX_VALUE, itemPanel.preferredSize.height)
        itemsPanel.add(itemPanel)
        conversationPanels[conversation.id] = itemPanel
    }
}