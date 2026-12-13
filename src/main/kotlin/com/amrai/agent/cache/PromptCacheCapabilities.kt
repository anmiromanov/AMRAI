package com.amrai.agent.cache

import com.amrai.settings.configuration.ConfigurationSettings
import com.amrai.settings.service.ServiceType

/**
 * Provider support for prompt caching.
 *
 * @property explicitBreakpoints the provider accepts explicit `cache_control` markers.
 * @property automaticPrefixCache the provider caches stable prefixes on its own.
 * @property cacheUsageFields usage responses expose cache hit/read/creation counters.
 */
internal data class PromptCacheCapabilities(
    val explicitBreakpoints: Boolean,
    val automaticPrefixCache: Boolean,
    val cacheUsageFields: Boolean,
)

internal fun capabilitiesFor(provider: ServiceType): PromptCacheCapabilities = when (provider) {
    // Koog's Anthropic client ignores Message.cacheControl, so the plugin injects
    // cache_control into the serialized request.
    // TODO: Koog 0.8.0 does not parse Anthropic `cache_creation_input_tokens` /
    //  `cache_read_input_tokens`, so `cacheUsageFields` stays false and Anthropic metrics
    //  remain unavailable until the client surfaces them.
    ServiceType.ANTHROPIC -> PromptCacheCapabilities(
        explicitBreakpoints = true,
        automaticPrefixCache = false,
        cacheUsageFields = false,
    )

    ServiceType.OPENAI,
    ServiceType.DEEPSEEK,
    ServiceType.PROXYAI -> PromptCacheCapabilities(
        explicitBreakpoints = false,
        automaticPrefixCache = true,
        cacheUsageFields = true,
    )

    // OpenAI-compatible routers (e.g. routerai.ru) forward `cache_control` to Anthropic/Gemini.
    ServiceType.CUSTOM_OPENAI -> PromptCacheCapabilities(
        explicitBreakpoints = true,
        automaticPrefixCache = false,
        cacheUsageFields = true,
    )

    // Google reports no cached-token counter in Koog's usage DTO; the rest have no cache API.
    ServiceType.GOOGLE,
    ServiceType.MISTRAL,
    ServiceType.LLAMA_CPP,
    ServiceType.OLLAMA,
    ServiceType.INCEPTION -> PromptCacheCapabilities(
        explicitBreakpoints = false,
        automaticPrefixCache = false,
        cacheUsageFields = false,
    )
}

internal object PromptCacheSettings {
    private const val ENABLED_PROPERTY = "amrai.promptCaching"

    fun isEnabled(): Boolean {
        System.getProperty(ENABLED_PROPERTY)?.let { return it.toBoolean() }
        return runCatching { ConfigurationSettings.getState().promptCachingEnabled }.getOrDefault(true)
    }
}
