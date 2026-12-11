package com.amrai.toolwindow.chat

import com.intellij.openapi.components.service
import com.amrai.settings.configuration.ChatFontSizeSettings
import com.amrai.settings.configuration.ConfigurationSettings
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class ChatFontSizeTest : IntegrationTest() {

    fun testShouldClampPersistedOffsetToSupportedRange() {
        val chatSettings = service<ConfigurationSettings>().state.chatCompletionSettings

        chatSettings.chatFontSizeOffset = ChatFontSizeSettings.MAX_OFFSET + 5
        assertThat(ChatFontSize.currentOffset()).isEqualTo(ChatFontSizeSettings.MAX_OFFSET)

        chatSettings.chatFontSizeOffset = ChatFontSizeSettings.MIN_OFFSET - 5
        assertThat(ChatFontSize.currentOffset()).isEqualTo(ChatFontSizeSettings.MIN_OFFSET)
    }

    fun testShouldPersistAdjustedOffset() {
        val chatSettings = service<ConfigurationSettings>().state.chatCompletionSettings
        chatSettings.chatFontSizeOffset = 0

        ChatFontSize.adjust(1)
        ChatFontSize.adjust(1)

        assertThat(chatSettings.chatFontSizeOffset).isEqualTo(2)
        assertThat(ChatFontSize.currentOffset()).isEqualTo(2)
    }

    fun testShouldDisableFurtherAdjustmentAtBounds() {
        val chatSettings = service<ConfigurationSettings>().state.chatCompletionSettings

        chatSettings.chatFontSizeOffset = ChatFontSizeSettings.MIN_OFFSET
        assertThat(ChatFontSize.canAdjust(-1)).isFalse()
        assertThat(ChatFontSize.canAdjust(1)).isTrue()

        chatSettings.chatFontSizeOffset = ChatFontSizeSettings.MAX_OFFSET
        assertThat(ChatFontSize.canAdjust(1)).isFalse()
        assertThat(ChatFontSize.canAdjust(-1)).isTrue()
    }

    fun testShouldNotProduceFontSizeBelowMinimum() {
        val chatSettings = service<ConfigurationSettings>().state.chatCompletionSettings
        chatSettings.chatFontSizeOffset = ChatFontSizeSettings.MIN_OFFSET

        assertThat(ChatFontSize.fontSize()).isGreaterThanOrEqualTo(ChatFontSizeSettings.MIN_FONT_SIZE)
        assertThat(ChatFontSize.createFont().size).isEqualTo(ChatFontSize.fontSize())
    }
}
