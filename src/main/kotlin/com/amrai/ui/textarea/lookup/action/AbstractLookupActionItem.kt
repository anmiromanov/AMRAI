package com.amrai.ui.textarea.lookup.action

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.amrai.ui.textarea.lookup.AbstractLookupItem
import com.amrai.ui.textarea.lookup.LookupActionItem

abstract class AbstractLookupActionItem : AbstractLookupItem(), LookupActionItem {

    override fun setPresentation(element: LookupElement, presentation: LookupElementPresentation) {
        presentation.icon = icon
        presentation.itemText = displayName
        presentation.isItemTextBold = false
    }

    override fun getLookupString(): String {
        return displayName
    }
}
