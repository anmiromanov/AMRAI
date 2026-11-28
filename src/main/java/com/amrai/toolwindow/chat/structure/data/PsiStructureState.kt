package com.amrai.toolwindow.chat.structure.data

import com.amrai.psistructure.models.ClassStructure
import com.amrai.ui.textarea.header.tag.TagDetails

sealed class PsiStructureState {

    data class UpdateInProgress(
        val currentlyAnalyzedTags: Set<TagDetails>,
    ) : PsiStructureState()

    data object Disabled : PsiStructureState()

    data class Content(
        val currentlyAnalyzedTags: Set<TagDetails>,
        val elements: Set<ClassStructure>
    ) : PsiStructureState()
}