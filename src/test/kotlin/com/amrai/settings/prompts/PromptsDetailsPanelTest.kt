package com.amrai.settings.prompts

import com.intellij.openapi.util.Disposer
import com.amrai.settings.prompts.form.details.CoreActionPromptDetails
import com.amrai.settings.prompts.form.details.CoreActionsDetailsPanel
import testsupport.IntegrationTest

class PromptsDetailsPanelTest : IntegrationTest() {
    fun testCreatesEditorWithCrlfPromptAndReleasesOnDispose() {
        val disposable = Disposer.newDisposable()
        try {
            val panel = CoreActionsDetailsPanel(disposable)
            panel.updateData(
                CoreActionPromptDetails(
                    name = "Inline Edit",
                    instructions = "line1\r\nline2",
                    code = "INLINE_EDIT"
                )
            )
            assertNotNull(panel.getPanel())
        } finally {
            Disposer.dispose(disposable)
        }
    }
}
