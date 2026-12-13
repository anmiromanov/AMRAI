package com.amrai.agent.strategy

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import com.intellij.openapi.vfs.LocalFileSystem
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.io.File

class ReferencedFileContextDedupTest : IntegrationTest() {

    fun testUnchangedFileAlreadyInHistoryBecomesReminder() {
        val (file, content) = tempFixture()
        val virtualPath = virtualPath(file)
        val history = listOf(
            Message.User("```kt:$virtualPath\n$content\n```", RequestMetaInfo.Empty)
        )

        val context = buildReferencedFilesContext(listOf(file.path), history)

        assertThat(context).contains("[File already in context: $virtualPath]")
        assertThat(context).doesNotContain(content)
    }

    fun testFileIsIncludedInFullWhenHistoryIsEmpty() {
        val (file, content) = tempFixture()

        val context = buildReferencedFilesContext(listOf(file.path), emptyList())

        assertThat(context).contains(content)
        assertThat(context).doesNotContain("[File already in context:")
    }

    fun testChangedFileIsIncludedInFullEvenWhenHistoryHasOldContent() {
        val (file, content) = tempFixture()
        val virtualPath = virtualPath(file)
        val history = listOf(
            Message.User("```kt:$virtualPath\n$content\nclass Added\n```", RequestMetaInfo.Empty)
        )

        val context = buildReferencedFilesContext(listOf(file.path), history)

        assertThat(context).contains(content)
        assertThat(context).doesNotContain("[File already in context:")
    }

    private fun tempFixture(): Pair<File, String> {
        val content = (1..20).joinToString("\n") { "line $it: example payload for dedup" }
        val file = File.createTempFile("DedupFixture", ".kt").apply {
            writeText(content)
            deleteOnExit()
        }
        return file to content
    }

    private fun virtualPath(file: File): String =
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)!!.path
}
