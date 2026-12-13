package com.amrai.agent.cache

import ai.koog.prompt.message.ResponseMetaInfo
import com.amrai.agent.AgentUsageEvent
import com.amrai.agent.clients.CacheAwareUsage
import com.amrai.agent.clients.toMetaInfo
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import kotlin.test.Test
import kotlin.time.Clock

@OptIn(ExperimentalSerializationApi::class)
class AgentUsageEventTest {

    // Mirrors the JSON configuration of Koog's OpenAI-compatible clients.
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        namingStrategy = JsonNamingStrategy.SnakeCase
    }

    @Test
    fun `cache fields default to null rather than zero`() {
        val event = AgentUsageEvent(usedTokens = 42)

        assertThat(event.cachedInputTokens).isNull()
        assertThat(event.cacheCreationTokens).isNull()
        assertThat(event.cacheReadTokens).isNull()
    }

    @Test
    fun `parses openai cached tokens fixture`() {
        val usage = decodeUsage(
            """
            {"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280,
             "prompt_tokens_details":{"cached_tokens":900}}
            """
        )

        val cache = requireNotNull(usage.toMetaInfo(Clock.System).promptCacheUsage())

        assertThat(cache.cachedInputTokens).isEqualTo(900L)
        assertThat(cache.cacheReadTokens).isNull()
        assertThat(cache.cacheCreationTokens).isNull()
    }

    @Test
    fun `parses deepseek prompt cache hit tokens fixture`() {
        val usage = decodeUsage(
            """
            {"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280,
             "prompt_cache_hit_tokens":1000,"prompt_cache_miss_tokens":200}
            """
        )

        val cache = requireNotNull(usage.toMetaInfo(Clock.System).promptCacheUsage())

        assertThat(cache.cacheReadTokens).isEqualTo(1000L)
        assertThat(cache.cachedInputTokens).isNull()
    }

    @Test
    fun `parses anthropic cache read and creation tokens from router usage`() {
        val usage = decodeUsage(
            """
            {"prompt_tokens":1200,"completion_tokens":80,"total_tokens":1280,
             "cache_read_input_tokens":800,"cache_creation_input_tokens":100}
            """
        )

        val cache = requireNotNull(usage.toMetaInfo(Clock.System).promptCacheUsage())

        assertThat(cache.cacheReadTokens).isEqualTo(800L)
        assertThat(cache.cacheCreationTokens).isEqualTo(100L)
        assertThat(cache.cachedInputTokens).isNull()
    }

    @Test
    fun `fixtures without cache fields produce no cache usage`() {
        val usage = decodeUsage("""{"prompt_tokens":100,"completion_tokens":5,"total_tokens":105}""")

        assertThat(usage.toMetaInfo(Clock.System).promptCacheUsage()).isNull()
    }

    @Test
    fun `cache metadata does not drop existing metadata`() {
        val metaInfo = ResponseMetaInfo.create(
            clock = Clock.System,
            inputTokensCount = 100,
            metadata = JsonObject(mapOf("credits" to JsonPrimitive(7)))
        ).withCacheUsage(
            PromptCacheUsage(cachedInputTokens = 10, cacheCreationTokens = 2, cacheReadTokens = 8)
        )

        assertThat(metaInfo.metadata!!.getValue("credits")).isEqualTo(JsonPrimitive(7))
        assertThat(metaInfo.promptCacheUsage()).isEqualTo(
            PromptCacheUsage(cachedInputTokens = 10, cacheCreationTokens = 2, cacheReadTokens = 8)
        )
    }

    private fun decodeUsage(fixture: String): CacheAwareUsage =
        json.decodeFromString(CacheAwareUsage.serializer(), fixture)
}
