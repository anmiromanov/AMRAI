package com.amrai.agent.cache

import com.amrai.settings.service.ServiceType
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class PromptCacheCapabilitiesTest {

    @Test
    fun `explicit cache breakpoints are enabled for anthropic and custom openai routers`() {
        listOf(ServiceType.ANTHROPIC, ServiceType.CUSTOM_OPENAI).forEach { provider ->
            assertThat(capabilitiesFor(provider).explicitBreakpoints)
                .`as`("explicit breakpoints for %s", provider)
                .isTrue()
        }

        ServiceType.values()
            .filter { it != ServiceType.ANTHROPIC && it != ServiceType.CUSTOM_OPENAI }
            .forEach { provider ->
                assertThat(capabilitiesFor(provider).explicitBreakpoints)
                    .`as`("explicit breakpoints for %s", provider)
                    .isFalse()
            }
    }

    @Test
    fun `automatic prefix cache is reported for openai compatible providers`() {
        assertThat(capabilitiesFor(ServiceType.OPENAI).automaticPrefixCache).isTrue()
        assertThat(capabilitiesFor(ServiceType.DEEPSEEK).automaticPrefixCache).isTrue()
        assertThat(capabilitiesFor(ServiceType.PROXYAI).automaticPrefixCache).isTrue()

        assertThat(capabilitiesFor(ServiceType.CUSTOM_OPENAI).automaticPrefixCache).isFalse()
        assertThat(capabilitiesFor(ServiceType.ANTHROPIC).automaticPrefixCache).isFalse()
    }

    @Test
    fun `usage cache fields are read only where a client exposes them`() {
        listOf(ServiceType.OPENAI, ServiceType.DEEPSEEK, ServiceType.PROXYAI, ServiceType.CUSTOM_OPENAI)
            .forEach { provider ->
                assertThat(capabilitiesFor(provider).cacheUsageFields)
                    .`as`("cache usage fields for %s", provider)
                    .isTrue()
            }

        listOf(
            ServiceType.ANTHROPIC,
            ServiceType.GOOGLE,
            ServiceType.MISTRAL,
            ServiceType.LLAMA_CPP,
            ServiceType.OLLAMA,
            ServiceType.INCEPTION,
        ).forEach { provider ->
            assertThat(capabilitiesFor(provider).cacheUsageFields)
                .`as`("cache usage fields for %s", provider)
                .isFalse()
        }
    }

    @Test
    fun `system property disables prompt caching`() {
        val property = "amrai.promptCaching"
        val previous = System.getProperty(property)
        try {
            System.setProperty(property, "false")
            assertThat(PromptCacheSettings.isEnabled()).isFalse()

            System.setProperty(property, "true")
            assertThat(PromptCacheSettings.isEnabled()).isTrue()
        } finally {
            if (previous == null) {
                System.clearProperty(property)
            } else {
                System.setProperty(property, previous)
            }
        }
    }
}
