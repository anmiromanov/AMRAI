package com.amrai.agent.cache

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test

class AnthropicCacheRequestTest {

    private val json = Json

    private val request = """
        {
          "model": "claude-sonnet-4-5-20250929",
          "max_tokens": 1024,
          "system": [
            {"type": "text", "text": "You are an agent"},
            {"type": "text", "text": "# Project instructions (PROXYAI.md)\nUse Kotlin"}
          ],
          "messages": [
            {"role": "user", "content": [{"type": "text", "text": "Fix the bug"}]}
          ],
          "tools": [
            {"name": "Read", "description": "Reads a file", "input_schema": {"type": "object"}},
            {"name": "Bash", "description": "Runs a command", "input_schema": {"type": "object"}}
          ]
        }
    """.trimIndent()

    @Test
    fun `marks the last system block and the last tool only`() {
        val root = parse(AnthropicCacheControlInjector.inject(request))

        val system = root.getValue("system").jsonArray
        assertThat(system[0].jsonObject.containsKey("cache_control")).isFalse()
        assertThat(system[1].jsonObject.cacheControlType()).isEqualTo("ephemeral")

        val tools = root.getValue("tools").jsonArray
        assertThat(tools[0].jsonObject.containsKey("cache_control")).isFalse()
        assertThat(tools[1].jsonObject.cacheControlType()).isEqualTo("ephemeral")
    }

    @Test
    fun `marks the penultimate history message but not the current turn`() {
        val body = """
            {
              "model": "claude-sonnet-4-5-20250929",
              "system": [{"type": "text", "text": "You are an agent"}],
              "messages": [
                {"role": "user", "content": [{"type": "text", "text": "Fix the bug"}]},
                {"role": "assistant", "content": [{"type": "tool_use", "id": "t1", "name": "Read"}]},
                {"role": "user", "content": [{"type": "tool_result", "tool_use_id": "t1", "content": "file"}]}
              ]
            }
        """.trimIndent()

        val messages = parse(AnthropicCacheControlInjector.inject(body))
            .getValue("messages").jsonArray

        // Penultimate assistant turn is the stable prefix; the last tool result stays uncached.
        assertThat((messages[1].jsonObject.getValue("content").jsonArray.single().jsonObject).cacheControlType())
            .isEqualTo("ephemeral")
        assertThat(messages[2].jsonObject.getValue("content").jsonArray.single().jsonObject
            .containsKey("cache_control")).isFalse()
    }

    @Test
    fun `wraps a plain string penultimate message into a cached text block`() {
        val body = """
            {
              "messages": [
                {"role": "user", "content": "first"},
                {"role": "assistant", "content": "second"},
                {"role": "user", "content": "current"}
              ]
            }
        """.trimIndent()

        val messages = parse(AnthropicCacheControlInjector.inject(body))
            .getValue("messages").jsonArray

        val block = messages[1].jsonObject.getValue("content").jsonArray.single().jsonObject
        assertThat(block.getValue("text").toString().trim('"')).isEqualTo("second")
        assertThat(block.cacheControlType()).isEqualTo("ephemeral")
        assertThat(messages[2].jsonObject.getValue("content").toString()).isEqualTo("\"current\"")
    }

    @Test
    fun `never marks user messages`() {
        val root = parse(AnthropicCacheControlInjector.inject(request))

        val userContent = root.getValue("messages").jsonArray.single().jsonObject
            .getValue("content").jsonArray
        assertThat(userContent).allSatisfy { part ->
            assertThat(part.jsonObject.containsKey("cache_control")).isFalse()
        }
    }

    @Test
    fun `repeated injection keeps the same stable prefix`() {
        val once = AnthropicCacheControlInjector.inject(request)
        val twice = AnthropicCacheControlInjector.inject(once)

        assertThat(twice).isEqualTo(once)
    }

    @Test
    fun `leaves requests without system and tools unchanged`() {
        val body = """{"model":"claude","messages":[{"role":"user","content":"hi"}]}"""

        assertThat(AnthropicCacheControlInjector.inject(body)).isEqualTo(body)
    }

    @Test
    fun `keeps the request intact when a section is already marked`() {
        val marked = parse(request).let { root ->
            val system = root.getValue("system").jsonArray
            val tools = root.getValue("tools").jsonArray
            JsonObject(
                root + mapOf(
                    "system" to JsonArray(
                        system.dropLast(1) + JsonObject(
                            system.last().jsonObject + ("cache_control" to cacheControl())
                        )
                    ),
                    "tools" to JsonArray(
                        tools.dropLast(1) + JsonObject(
                            tools.last().jsonObject + ("cache_control" to cacheControl())
                        )
                    )
                )
            ).toString()
        }

        assertThat(AnthropicCacheControlInjector.inject(marked)).isEqualTo(marked)
    }

    private fun parse(body: String): JsonObject = json.parseToJsonElement(body).jsonObject

    private fun cacheControl() = json.parseToJsonElement("""{"type":"ephemeral"}""")

    private fun JsonObject.cacheControlType(): String? =
        (get("cache_control") as? JsonObject)?.get("type")?.toString()?.trim('"')
}
