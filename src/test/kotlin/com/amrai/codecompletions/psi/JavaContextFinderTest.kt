package com.amrai.codecompletions.psi

import com.intellij.openapi.editor.VisualPosition
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiJavaFile
import com.intellij.psi.PsiMethod
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.amrai.util.file.FileUtil.getResourceContent
import org.assertj.core.api.Assertions.assertThat

class JavaContextFinderTest : BasePlatformTestCase() {

    private val contextFinder = JavaContextFinder()

    fun testFindEnclosingContextMethod() {
        val file = myFixture.configureByText(
            "Util.java",
            getResourceContent("/codecompletions/psi/java.txt")
        )
        val psiElement =
            file.findElementAt(myFixture.editor.visualPositionToOffset(VisualPosition(15, 4)))
        val enclosingElement = contextFinder.findEnclosingContext(psiElement!!)
        assertThat(enclosingElement)
            .isInstanceOf(PsiMethod::class.java)
            .extracting("name")
            .isEqualTo("randomStrings")
    }

    fun testFindEnclosingContextClass() {
        val file = myFixture.configureByText(
            "Util.java",
            getResourceContent("/codecompletions/psi/java.txt")
        )
        val psiElement =
            file.findElementAt(myFixture.editor.visualPositionToOffset(VisualPosition(13, 2)))
        val contextFinder = contextFinder
        val enclosingElement = contextFinder.findEnclosingContext(psiElement!!)
        assertThat(enclosingElement)
            .isInstanceOf(PsiClass::class.java)
            .extracting("name")
            .isEqualTo("Util")
    }

    fun testFindRelevantElements() {
        val file = myFixture.configureByText(
            "Util.java",
            getResourceContent("/codecompletions/psi/java.txt")
        )
        val psiMethod =
            (file as PsiJavaFile).classes[0].findMethodsByName("randomStrings", false)[0]
        val relevantElements = contextFinder.findRelevantElements(psiMethod, psiMethod)
        assertThat(relevantElements)
            .hasSize(5)
            .extracting("text")
            .containsExactlyInAnyOrder(
                "String",
                "List<String>",
                "int",
                "IntStream.range(0, number).mapToObj(i -> Math.floor(100 * Math.random()) + \"\").toList()",
                "String test"
            )
    }

    fun testFindRelevantElementsForClassContainsClassFields() {
        val file = myFixture.configureByText(
            "Util.java",
            getResourceContent("/codecompletions/psi/java.txt")
        )
        val psiClass = (file as PsiJavaFile).classes[0]
        val relevantElements = contextFinder.findRelevantElements(psiClass, psiClass)
        assertThat(relevantElements)
            .extracting("text")
            .contains("String test")
    }

    fun testFindRelevantElementsForClassDoesNotDescendIntoMethods() {
        val file = myFixture.configureByText(
            "Util.java",
            getResourceContent("/codecompletions/psi/java.txt")
        )
        val psiClass = (file as PsiJavaFile).classes[0]
        val relevantElements = contextFinder.findRelevantElements(psiClass, psiClass)
        assertThat(relevantElements)
            .extracting("text")
            .doesNotContain(
                "IntStream.range(0, number).mapToObj(i -> Math.floor(100 * Math.random()) + \"\").toList()"
            )
    }

    fun testFindRelevantElementsForClassIgnoresFieldsFromOtherFiles() {
        myFixture.configureByText(
            "Other.java",
            """
            package com.amrai.actions;

            public class Other {
              private int counter;
            }
            """.trimIndent()
        )
        val file = myFixture.configureByText(
            "Util.java",
            """
            package com.amrai.actions;

            public class Util extends Other {
              private final String test;
            }
            """.trimIndent()
        )
        val psiClass = (file as PsiJavaFile).classes[0]
        val relevantElements = contextFinder.findRelevantElements(psiClass, psiClass)
        assertThat(relevantElements)
            .extracting("text")
            .contains("String test")
            .doesNotContain("int counter")
    }

    fun testFindRelevantElementsForClassIgnoresNestedClassFields() {
        val file = myFixture.configureByText(
            "Outer.java",
            """
            package com.amrai.actions;

            public class Outer {
              private String outerField;

              public static class Nested {
                private int nestedField;
              }
            }
            """.trimIndent()
        )
        val psiClass = (file as PsiJavaFile).classes[0]
        val relevantElements = contextFinder.findRelevantElements(psiClass, psiClass)
        assertThat(relevantElements)
            .extracting("text")
            .contains("String outerField")
            .doesNotContain("int nestedField")
    }

    fun testFindContextForClassResolvesFieldTypeSourceElements() {
        myFixture.configureByText(
            "Dependency.java",
            """
            package com.amrai.actions;

            public class Dependency {
            }
            """.trimIndent()
        )
        val file = myFixture.configureByText(
            "Consumer.java",
            """
            package com.amrai.actions;

            public class Consumer {
              private Dependency dependency;
            }
            """.trimIndent()
        )
        val psiClass = (file as PsiJavaFile).classes[0]
        val infillContext = contextFinder.findContext(psiClass)
        assertThat(infillContext.contextElements)
            .extracting("psiElement.containingFile.name")
            .contains("Dependency.java")
    }

}

