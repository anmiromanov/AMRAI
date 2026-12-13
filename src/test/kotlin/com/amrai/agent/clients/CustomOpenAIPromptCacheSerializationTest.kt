package com.amrai.agent.clients

import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class CustomOpenAIPromptCacheSerializationTest {

    private val cacheProperty = "amrai.promptCaching"

    private val body = """
        {
          "model": "anthropic/claude-sonnet",
          "messages": [
            {"role": "system", "content": "You are an agent"},
            {"role": "assistant", "content": "previous answer"},
            {"role": "user", "content": "current question"}
          ],
          "tools": [
            {"type": "function", "function": {"name": "Read", "parameters": {"type": "object"}}}
          ]
        }
    """.trimIndent()

    @Test
    fun `injects cache control when the custom service opt-in is enabled`() {
        withPromptCaching("true") {
            val result = applyCustomOpenAIPromptCacheControl(body, enabled = true)

            assertThat(result)
                .contains("\"cache_control\"")
                .contains("\"ephemeral\"")
        }
    }

    @Test
    fun `keeps the request unchanged when the custom service opt-in is disabled`() {
        withPromptCaching("true") {
            assertThat(applyCustomOpenAIPromptCacheControl(body, enabled = false)).isEqualTo(body)
        }
    }

    @Test
    fun `keeps the request unchanged when prompt caching is globally disabled`() {
        withPromptCaching("false") {
            assertThat(applyCustomOpenAIPromptCacheControl(body, enabled = true)).isEqualTo(body)
        }
    }

    private fun withPromptCaching(value: String, block: () -> Unit) {
        val previous = System.getProperty(cacheProperty)
        try {
            System.setProperty(cacheProperty, value)
            block()
        } finally {
            if (previous == null) {
                System.clearProperty(cacheProperty)
            } else {
                System.setProperty(cacheProperty, previous)
            }
        }
    }
}
