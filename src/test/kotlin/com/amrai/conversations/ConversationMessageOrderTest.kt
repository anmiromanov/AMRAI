package com.amrai.conversations

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.amrai.conversations.message.Message
import org.assertj.core.api.Assertions.assertThat
import java.time.LocalDateTime

class ConversationMessageOrderTest : BasePlatformTestCase() {

    public override fun setUp() {
        super.setUp()
        ConversationsState.getInstance().conversations.clear()
        ConversationsState.getInstance().setCurrentConversation(null)
    }

    fun testSortedConversationsKeepsNewestFirstOnEqualTimestamps() {
        val state = ConversationsState.getInstance()
        try {
            val timestamp = LocalDateTime.of(2026, 2, 4, 10, 0)
            val first = Conversation().apply {
                createdOn = timestamp
                updatedOn = timestamp
            }
            val second = Conversation().apply {
                createdOn = timestamp
                updatedOn = timestamp
            }
            state.conversations.add(first)
            state.conversations.add(second)

            val sortedIds = ConversationService.getInstance().sortedConversations.map { it.id }

            assertThat(sortedIds).containsExactly(second.id, first.id)
        } finally {
            state.conversations.clear()
            state.setCurrentConversation(null)
        }
    }

    fun testSaveMessageUpdatesExistingMessageWithoutReorderingOrDuplication() {
        val state = ConversationsState.getInstance()
        try {
            val service = ConversationService.getInstance()
            val conversation = service.createConversation()
            val first = Message("FIRST_PROMPT")
            first.response = "OLD_RESPONSE"
            val second = Message("SECOND_PROMPT")
            second.response = "SECOND_RESPONSE"
            conversation.addMessage(first)
            conversation.addMessage(second)
            service.addConversation(conversation)

            first.response = "UPDATED_RESPONSE"
            service.saveMessage(conversation, first)

            assertThat(conversation.messages.map { it.prompt })
                .containsExactly("FIRST_PROMPT", "SECOND_PROMPT")
            assertThat(conversation.messages).hasSize(2)
            assertThat(conversation.messages.first().response).isEqualTo("UPDATED_RESPONSE")
        } finally {
            state.conversations.clear()
            state.setCurrentConversation(null)
        }
    }
}
