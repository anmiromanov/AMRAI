package com.amrai.toolwindow

import com.amrai.conversations.Conversation
import com.amrai.settings.configuration.ChatMode
import com.amrai.ui.textarea.header.tag.TagDetails

data class ToolWindowInitialState @JvmOverloads constructor(
    val conversation: Conversation,
    val tags: List<TagDetails> = emptyList(),
    val chatMode: ChatMode? = null,
)
