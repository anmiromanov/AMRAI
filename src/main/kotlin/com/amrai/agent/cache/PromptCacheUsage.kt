package com.amrai.agent.cache

import ai.koog.prompt.message.ResponseMetaInfo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Cache counters reported by a provider for a single completion.
 *
 * @property cachedInputTokens generic cached-prompt tokens (OpenAI `cached_tokens`).
 * @property cacheCreationTokens tokens written to the cache (Anthropic).
 * @property cacheReadTokens tokens read from the cache (Anthropic/DeepSeek).
 */
internal data class PromptCacheUsage(
    val cachedInputTokens: Long? = null,
    val cacheCreationTokens: Long? = null,
    val cacheReadTokens: Long? = null,
) {
    fun isEmpty(): Boolean =
        cachedInputTokens == null && cacheCreationTokens == null && cacheReadTokens == null
}

private const val CACHED_INPUT_TOKENS = "cached_input_tokens"
private const val CACHE_CREATION_TOKENS = "cache_creation_tokens"
private const val CACHE_READ_TOKENS = "cache_read_tokens"

internal fun ResponseMetaInfo.withCacheUsage(usage: PromptCacheUsage?): ResponseMetaInfo {
    if (usage == null || usage.isEmpty()) return this
    val usageJson = buildJsonObject {
        usage.cachedInputTokens?.let { put(CACHED_INPUT_TOKENS, it) }
        usage.cacheCreationTokens?.let { put(CACHE_CREATION_TOKENS, it) }
        usage.cacheReadTokens?.let { put(CACHE_READ_TOKENS, it) }
    }
    val merged = JsonObject(
        buildMap {
            metadata?.forEach { (key, value) -> put(key, value) }
            usageJson.forEach { (key, value) -> put(key, value) }
        }
    )
    return copy(metadata = merged)
}

internal fun ResponseMetaInfo.promptCacheUsage(): PromptCacheUsage? {
    val values = metadata ?: return null
    val usage = PromptCacheUsage(
        cachedInputTokens = values.longOrNull(CACHED_INPUT_TOKENS),
        cacheCreationTokens = values.longOrNull(CACHE_CREATION_TOKENS),
        cacheReadTokens = values.longOrNull(CACHE_READ_TOKENS),
    )
    return usage.takeUnless { it.isEmpty() }
}

private fun JsonObject.longOrNull(key: String): Long? =
    this[key]?.jsonPrimitive?.longOrNull
