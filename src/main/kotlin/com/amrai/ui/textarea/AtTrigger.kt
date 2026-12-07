package com.amrai.ui.textarea

object AtTrigger {
    /**
     * The lookup is anchored to the "@" token under the caret, so text that merely contains an "@"
     * (e.g. re-typing "@" before an existing token, or pasting) must not restart it; only a lone
     * "@" that the caret is left directly behind and that ends the token opens the group lookup.
     *
     * @param text the document text after the change
     * @param insertOffset the offset the new text was inserted at
     * @param insertedText the inserted fragment
     * @param caretOffset the caret offset after the change
     */
    fun isAtSymbolTyped(
        text: String,
        insertOffset: Int,
        insertedText: String,
        caretOffset: Int
    ): Boolean {
        if (insertedText.length != 1 ||
            insertedText[0] != PromptTextFieldConstants.AT_SYMBOL[0]
        ) {
            return false
        }

        if (caretOffset <= 0 ||
            caretOffset > text.length ||
            caretOffset != insertOffset + 1 ||
            text.getOrNull(caretOffset - 1) != PromptTextFieldConstants.AT_SYMBOL[0]
        ) {
            return false
        }

        return AtLookupToken.from(text, caretOffset)?.endOffset == caretOffset
    }
}
