package com.amrai.agent.outline

import com.intellij.openapi.application.WriteAction
import org.assertj.core.api.Assertions.assertThat
import testsupport.IntegrationTest

class FileOutlineProviderTest : IntegrationTest() {

    fun `test java outline contains class methods signatures and lines`() {
        val file = myFixture.addFileToProject(
            "src/outline/Foo.java",
            """
            package p;
            public class Foo {
                private int value;
                public int get() { return value; }
                public void set(int v) { this.value = v; }
            }
            """.trimIndent(),
        )

        val outline = FileOutlineProvider.buildOutline(project, file.virtualFile)

        assertThat(outline.degraded).isFalse()
        val type = outline.nodes.single { it.name == "Foo" }
        assertThat(type.kind).isEqualTo("class")
        assertThat(type.startLine).isEqualTo(2)
        assertThat(type.children.map { it.name }).contains("get", "set", "value")

        val getter = type.children.single { it.name == "get" }
        assertThat(getter.kind).isEqualTo("method")
        assertThat(getter.startLine).isEqualTo(4)
        assertThat(getter.signature).contains("get")
        assertThat(getter.children).isEmpty()
    }

    fun `test kotlin outline returns declarations or degrades safely`() {
        val file = myFixture.addFileToProject(
            "src/outline/Foo.kt",
            """
            class Foo {
                fun hello(name: String): String = name
                val answer = 42
            }
            fun topLevel() {}
            """.trimIndent(),
        )

        val outline = FileOutlineProvider.buildOutline(project, file.virtualFile)

        assertThat(outline.nodes).isNotEmpty()
        if (outline.degraded) {
            assertThat(outline.nodes.map { it.name }).contains("Foo", "topLevel")
        } else {
            val type = outline.nodes.single { it.name == "Foo" }
            assertThat(type.children.map { it.name }).contains("hello", "answer")
        }
    }

    fun `test binary file falls back without exception`() {
        val file = myFixture.addFileToProject("src/outline/blob.bin", "")
        WriteAction.run<RuntimeException> {
            file.virtualFile.setBinaryContent(byteArrayOf(0, 1, 2, 3, -1, -2))
        }

        val outline = FileOutlineProvider.buildOutline(project, file.virtualFile)

        assertThat(outline.degraded).isTrue()
        assertThat(outline.nodes).isEmpty()
    }

    fun `test huge file falls back without exception`() {
        val file = myFixture.addFileToProject(
            "src/outline/Huge.kt",
            "// filler line\n".repeat(100_000),
        )

        val outline = FileOutlineProvider.buildOutline(project, file.virtualFile)

        assertThat(outline.degraded).isTrue()
    }

    fun `test render marks lines and signatures`() {
        val outline = FileOutline(
            nodes = listOf(
                OutlineNode(
                    kind = "class",
                    name = "Foo",
                    signature = "Foo",
                    startLine = 1,
                    endLine = 10,
                    children = listOf(
                        OutlineNode("method", "bar", "bar(x: Int)", 3, 5, emptyList())
                    ),
                )
            ),
            degraded = false,
        )

        val tree = FileOutlineProvider.render(outline, signaturesOnly = false)
        assertThat(tree).contains("Foo (class) [1-10]")
        assertThat(tree).contains("  bar(x: Int) (method) [3-5]")

        val flat = FileOutlineProvider.render(outline, signaturesOnly = true)
        assertThat(flat.lines().none { it.startsWith("  ") }).isTrue()
    }
}
