package com.amrai.agent.outline

import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest
import java.io.File

class RepoMapBuilderTest : IntegrationTest() {

    fun `test excludes build gradle node_modules and ignored files`() {
        myFixture.addFileToProject("src/main/kotlin/App.kt", "class App { fun run() {} }")
        myFixture.addFileToProject("build/Generated.kt", "class Generated { fun generate() {} }")
        myFixture.addFileToProject(".gradle/Cache.kt", "class Cache")
        myFixture.addFileToProject("node_modules/pkg/index.js", "function hidden() {}")
        myFixture.addFileToProject("secret/Ignored.kt", "class Ignored")
        writeSettings(listOf("secret/**"))

        val map = RepoMapBuilder(project).build()

        assertThat(map.text).contains("App.kt")
        assertThat(map.text).contains("App")
        assertThat(map.text).doesNotContain("Generated")
        assertThat(map.text).doesNotContain("Cache")
        assertThat(map.text).doesNotContain("hidden")
        assertThat(map.text).doesNotContain("Ignored")
    }

    fun `test map is deterministic across calls`() {
        myFixture.addFileToProject("src/A.kt", "class A")
        myFixture.addFileToProject("src/B.kt", "class B")
        myFixture.addFileToProject("src/nested/C.kt", "class C")

        val builder = RepoMapBuilder(project)
        val first = builder.build()
        val second = builder.build()

        assertThat(first.text).isEqualTo(second.text)
        assertThat(first.symbolCount).isEqualTo(second.symbolCount)
    }

    fun `test budget is respected and symbol-rich files come first`() {
        myFixture.addFileToProject(
            "src/Big.kt",
            (1..12).joinToString("\n") { "class Big$it" },
        )
        repeat(30) { index ->
            myFixture.addFileToProject("src/Small$index.kt", "class Small$index")
        }

        val map = RepoMapBuilder(project).build(maxTokens = 200)

        assertThat(map.tokenCount).isLessThanOrEqualTo(200)
        assertThat(map.truncated).isTrue()
        assertThat(map.text).contains("Big.kt")
    }

    fun `test empty project returns empty map`() {
        val map = RepoMapBuilder(project).build()

        assertThat(map.text).isEmpty()
        assertThat(map.fileCount).isZero()
        assertThat(map.tokenCount).isZero()
    }

    fun `test path and file type filters`() {
        myFixture.addFileToProject("src/main/kotlin/Included.kt", "class Included")
        myFixture.addFileToProject("src/main/java/Excluded.java", "public class Excluded {}")

        val map = RepoMapBuilder(project).build(path = "src/main/kotlin", fileType = "kotlin")

        assertThat(map.text).contains("Included")
        assertThat(map.text).doesNotContain("Excluded")
    }

    private fun writeSettings(ignoreEntries: List<String>) {
        val ignoreJson = ignoreEntries.joinToString(",") { "\"$it\"" }
        val file = File(project.basePath, ".proxyai/settings.json")
        file.parentFile.mkdirs()
        file.writeText("""{"ignore":[$ignoreJson],"permissions":{"allow":[],"ask":[],"deny":[]},"hooks":{}}""")
    }
}
