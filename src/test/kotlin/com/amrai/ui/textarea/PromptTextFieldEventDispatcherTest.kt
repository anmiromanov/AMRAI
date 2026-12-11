package com.amrai.ui.textarea

import java.awt.event.KeyEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class PromptTextFieldEventDispatcherTest {

    @Test
    fun shouldTreatCtrlAAsSelectAll() {
        assertThat(selectAll(controlDown = true)).isTrue()
    }

    @Test
    fun shouldTreatMetaAAsSelectAll() {
        assertThat(selectAll(metaDown = true)).isTrue()
    }

    @Test
    fun shouldIgnoreAltAUsedForTypingLocalCharacters() {
        assertThat(selectAll(altDown = true)).isFalse()
        assertThat(selectAll(controlDown = true, altDown = true)).isFalse()
    }

    @Test
    fun shouldIgnoreAltGraphAUsedForTypingLocalCharacters() {
        assertThat(selectAll(controlDown = true, altGraphDown = true)).isFalse()
        assertThat(selectAll(altDown = true, altGraphDown = true)).isFalse()
    }

    @Test
    fun shouldIgnoreOtherKeys() {
        assertThat(
            PromptTextFieldEventDispatcher.isSelectAllShortcut(
                KeyEvent.VK_B,
                controlDown = true,
                metaDown = false,
                altDown = false,
                altGraphDown = false
            )
        ).isFalse()
    }

    private fun selectAll(
        controlDown: Boolean = false,
        metaDown: Boolean = false,
        altDown: Boolean = false,
        altGraphDown: Boolean = false
    ): Boolean {
        return PromptTextFieldEventDispatcher.isSelectAllShortcut(
            KeyEvent.VK_A,
            controlDown,
            metaDown,
            altDown,
            altGraphDown
        )
    }
}
