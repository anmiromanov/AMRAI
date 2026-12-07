package com.amrai.compat

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PluginClassAvailabilityTest {

    @Test
    fun `detects present platform class`() {
        assertThat(PluginClassAvailability.isClassPresent("com.intellij.psi.PsiFile")).isTrue()
    }

    @Test
    fun `missing class is reported as absent without throwing`() {
        assertThat(PluginClassAvailability.isClassPresent("com.amrai.compat.MissingClassFromTest")).isFalse()
    }

    @Test
    fun `jcef class availability never throws`() {
        assertThat(runCatching { PluginClassAvailability.isJcefAvailable }.isSuccess).isTrue()
    }
}
