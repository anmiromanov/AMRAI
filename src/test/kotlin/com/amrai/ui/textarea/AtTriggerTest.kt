package com.amrai.ui.textarea

import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class AtTriggerTest {

    private fun isAtSymbolTyped(
        text: String,
        insertOffset: Int,
        insertedText: String = "@",
        caretOffset: Int = insertOffset + insertedText.length
    ) = AtTrigger.isAtSymbolTyped(text, insertOffset, insertedText, caretOffset)

    @Test
    fun `test typed at symbol opens the group lookup`() {
        assertThat(isAtSymbolTyped("@", 0)).isTrue()
        assertThat(isAtSymbolTyped("hello @", 6)).isTrue()
        assertThat(isAtSymbolTyped("first line\n@", 11)).isTrue()
    }

    @Test
    fun `test at symbol typed before existing text opens the group lookup`() {
        assertThat(isAtSymbolTyped("@bc", 0)).isTrue()
    }

    @Test
    fun `test at symbol extending a group filter keeps the lookup open`() {
        assertThat(isAtSymbolTyped("@mcp@", 4)).isTrue()
    }

    @Test
    fun `test inserting at symbol mid token does not reopen the lookup`() {
        // "fi@le@": the typed "@" is not immediately before the caret, so it must not trigger.
        assertThat(isAtSymbolTyped("fi@le@", 2, caretOffset = 5)).isFalse()
    }

    @Test
    fun `test at symbol right before caret opens the lookup`() {
        assertThat(isAtSymbolTyped("@file@", 5)).isTrue()
    }

    @Test
    fun `test at symbol typed before an existing token does not reopen the lookup`() {
        // Caret ends up at the "@" of an already complete token, e.g. "file@mcp" -> "file@@mcp".
        assertThat(isAtSymbolTyped("@@mcp", 4, caretOffset = 4)).isFalse()
    }

    @Test
    fun `test multiple character insert containing at symbol is not a trigger`() {
        assertThat(isAtSymbolTyped("file@", 0, insertedText = "file@")).isFalse()
    }

    @Test
    fun `test other characters are not a trigger`() {
        assertThat(isAtSymbolTyped("a", 0, insertedText = "a")).isFalse()
    }

    @Test
    fun `test caret move away from typed at symbol is not a trigger`() {
        assertThat(isAtSymbolTyped("@", 0, caretOffset = 0)).isFalse()
        assertThat(isAtSymbolTyped("foo@", 3)).isTrue()
        assertThat(isAtSymbolTyped("foo@bar", 3, caretOffset = 2)).isFalse()
    }

    @Test
    fun `test caret past document end is not a trigger`() {
        assertThat(AtTrigger.isAtSymbolTyped("@", 0, "@", 5)).isFalse()
    }
}
