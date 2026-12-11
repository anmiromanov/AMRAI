package com.amrai.toolwindow.chat

import com.intellij.openapi.components.service
import com.intellij.util.ui.JBUI
import com.amrai.settings.configuration.ChatFontSizeSettings
import com.amrai.settings.configuration.ConfigurationSettings
import java.awt.Font
import javax.swing.JTextPane
import kotlin.math.max

/**
 * Applies a persisted offset to the chat message font size.
 */
object ChatFontSize {

    @JvmStatic
    fun canAdjust(delta: Int): Boolean {
        val offset = currentOffset()
        return if (delta < 0) {
            offset > ChatFontSizeSettings.MIN_OFFSET
        } else {
            offset < ChatFontSizeSettings.MAX_OFFSET
        }
    }

    @JvmStatic
    fun adjust(delta: Int) {
        val settings = service<ConfigurationSettings>()
        val chatSettings = settings.state.chatCompletionSettings
        chatSettings.chatFontSizeOffset =
            ChatFontSizeSettings.normalizeOffset(currentOffset() + delta)
    }

    @JvmStatic
    fun apply(textPane: JTextPane) {
        textPane.font = createFont()
    }

    @JvmStatic
    fun createFont(): Font {
        return JBUI.Fonts.label().deriveFont(fontSize().toFloat())
    }

    @JvmStatic
    fun fontSize(): Int {
        return max(
            ChatFontSizeSettings.MIN_FONT_SIZE,
            JBUI.Fonts.label().size + currentOffset()
        )
    }

    @JvmStatic
    fun currentOffset(): Int {
        return ChatFontSizeSettings.normalizeOffset(
            service<ConfigurationSettings>().state.chatCompletionSettings.chatFontSizeOffset
        )
    }
}
