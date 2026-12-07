package com.amrai.toolwindow.chat

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.amrai.ui.textarea.header.tag.FileTagDetails
import com.amrai.ui.textarea.header.tag.FolderTagDetails
import com.amrai.ui.textarea.header.tag.TagDetails
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class ChatContextSupportTest : IntegrationTest() {

    fun `test referenced file content reflects document edits`() {
        val virtualFile = myFixture.addFileToProject("context/Refreshed.kt", "class Before").virtualFile
        val tag = FileTagDetails(virtualFile)

        assertThat(contentOf(tag)).isEqualTo("class Before")

        val document = FileDocumentManager.getInstance().getDocument(virtualFile)!!
        ApplicationManager.getApplication().runWriteAction {
            document.setText("class After")
        }

        assertThat(contentOf(tag)).isEqualTo("class After")
    }

    fun `test folder tag expands into contained files`() {
        val first = myFixture.addFileToProject("context/folder/First.kt", "class First").virtualFile
        val second =
            myFixture.addFileToProject("context/folder/nested/Second.kt", "class Second").virtualFile

        val referencedFiles =
            ChatContextSupport.getReferencedFiles(project, listOf(FolderTagDetails(first.parent)))

        assertThat(referencedFiles.map { it.filePath })
            .containsExactlyInAnyOrder(first.path, second.path)
        assertThat(referencedFiles.map { it.fileContent })
            .containsExactlyInAnyOrder("class First", "class Second")
    }

    fun `test deleted referenced file is skipped without failing`() {
        val virtualFile =
            myFixture.addFileToProject("context/Deleted.kt", "class Deleted").virtualFile
        val tag = FileTagDetails(virtualFile)

        ApplicationManager.getApplication().runWriteAction {
            virtualFile.delete(this)
        }

        assertThat(ChatContextSupport.getReferencedFiles(project, listOf(tag))).isEmpty()
    }

    private fun contentOf(tag: TagDetails): String =
        ChatContextSupport.getReferencedFiles(project, listOf(tag)).single().fileContent
}
