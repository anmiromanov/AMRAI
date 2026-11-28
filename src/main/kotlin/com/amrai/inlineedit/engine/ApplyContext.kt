package com.amrai.inlineedit.engine

import com.intellij.openapi.editor.ex.EditorEx
import com.amrai.inlineedit.InlineEditInlay
import com.amrai.inlineedit.InlineEditSubmissionHandler

data class ApplyContext(
    val editor: EditorEx,
    val inlay: InlineEditInlay,
    val submissionHandler: InlineEditSubmissionHandler,
    val promptText: String,
    val lastAssistantResponse: String
)

