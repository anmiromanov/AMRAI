package com.amrai.agent.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class OpenAICacheControlInjectorTest {

    private val json = Json

    private val request = """
        {
          "model": "anthropic/claude-sonnet",
          "messages": [
            {"role": "system", "content": "You are an agent"},
            {"role": "assistant", "content": "previous answer"},
            {"role": "user", "content": "current question"}
          ],
          "tools": [
            {"type": "function", "function": {"name": "Read", "parameters": {"type": "object"}}},
            {"type": "function", "function": {"name": "Bash", "parameters": {"type": "object"}}}
          ]
        }
    """.trimIndent()

    @Test
    fun `marks the system message penultimate history and last tool`() {
        val root = parse(OpenAICacheControlInjector.inject(request))
        val messages = root.getValue("messages").jsonArray

        assertThat(messages[0].jsonObject.contentBlockCacheControl()).isEqualTo("ephemeral")
        assertThat(messages[1].jsonObject.contentBlockCacheControl()).isEqualTo("ephemeral")
        assertThat(messages[2].jsonObject.containsKey("cache_control")).isFalse()
        assertThat(messages[2].jsonObject.getValue("content").toString()).isEqualTo("\"current question\"")

        val tools = root.getValue("tools").jsonArray
        assertThat(tools[0].jsonObject.containsKey("cache_control")).isFalse()
        assertThat(tools[1].jsonObject.cacheControlType()).isEqualTo("ephemeral")
    }

    @Test
    fun `repeated injection keeps the same breakpoints`() {
        val once = OpenAICacheControlInjector.inject(request)
        val twice = OpenAICacheControlInjector.inject(once)

        assertThat(twice).isEqualTo(once)
    }

    @Test
    fun `leaves requests without messages unchanged`() {
        val body = """{"model":"anthropic/claude-sonnet"}"""

        assertThat(OpenAICacheControlInjector.inject(body)).isEqualTo(body)
    }

    private fun parse(body: String): JsonObject = json.parseToJsonElement(body).jsonObject

    private fun JsonObject.cacheControlType(): String? =
        (get("cache_control") as? JsonObject)?.get("type")?.toString()?.trim('"')

    private fun JsonObject.contentBlockCacheControl(): String? {
        val content = get("content") as? JsonArray ?: return null
        return (content.single() as? JsonObject)?.cacheControlType()
    }
}
