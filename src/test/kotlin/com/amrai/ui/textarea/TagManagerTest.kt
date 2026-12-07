package com.amrai.ui.textarea

import com.amrai.ui.textarea.header.tag.EditorTagDetails
import com.amrai.ui.textarea.header.tag.TagManager
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class TagManagerTest : IntegrationTest() {

    fun `test tag manager keeps configured number of unselected editor tags`() {
        val files = (1..6).map {
            myFixture.configureByText("File$it.java", "class File$it {}").virtualFile
        }
        val tagManager = TagManager { 4 }

        files.forEach { file ->
            tagManager.addTag(EditorTagDetails(file).apply { selected = false })
        }

        assertThat(tagManager.getTags().filterIsInstance<EditorTagDetails>().map { it.virtualFile.name })
            .containsExactly("File3.java", "File4.java", "File5.java", "File6.java")
    }
}
