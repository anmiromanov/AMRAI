package com.amrai.agent.cache

import com.amrai.agent.agentJson
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Adds Anthropic `cache_control` breakpoints to the serialized request body.
 *
 * Koog 0.8.0 does not serialize `Message.cacheControl` for Anthropic, so the stable prefix
 * (system prompt with project instructions, the tool list and the conversation prefix) is marked
 * on the wire instead. The markers go on the last system block, the last tool and the penultimate
 * history message; the current (last) user turn is left uncached so caching a dynamic message does
 * not add cache-write costs. That is three breakpoints, within Anthropic's limit of four.
 */
internal object AnthropicCacheControlInjector {

    private const val CACHE_CONTROL = "cache_control"
    private val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }

    fun inject(body: String): String {
        val root = runCatching { agentJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return body
        val system = (root["system"] as? JsonArray)?.withCacheControlOnLast()
        val tools = (root["tools"] as? JsonArray)?.withCacheControlOnLast()
        val messages = (root["messages"] as? JsonArray)?.withCacheControlOnPenultimate()
        if (system == null && tools == null && messages == null) return body

        val updated = buildJsonObject {
            root.forEach { (key, value) ->
                when (key) {
                    "system" -> put(key, system ?: value)
                    "tools" -> put(key, tools ?: value)
                    "messages" -> put(key, messages ?: value)
                    else -> put(key, value)
                }
            }
        }
        return updated.toString()
    }

    /** Returns the array with `cache_control` on its last element, or null when nothing changed. */
    private fun JsonArray.withCacheControlOnLast(): JsonArray? {
        val last = lastOrNull() as? JsonObject ?: return null
        if (last.containsKey(CACHE_CONTROL)) return null
        return JsonArray(dropLast(1) + JsonObject(last + (CACHE_CONTROL to EPHEMERAL)))
    }

    /**
     * Returns the array with `cache_control` on the last content block of its penultimate message,
     * or null when there is no stable history or the block is already marked.
     */
    private fun JsonArray.withCacheControlOnPenultimate(): JsonArray? {
        if (size < 2) return null
        val index = size - 2
        val message = this[index] as? JsonObject ?: return null
        val marked = message.withCacheControlOnContent() ?: return null
        return JsonArray(take(index) + marked + drop(index + 1))
    }

    private fun JsonObject.withCacheControlOnContent(): JsonObject? {
        return when (val content = this["content"]) {
            is JsonArray -> {
                val last = content.lastOrNull() as? JsonObject ?: return null
                if (last.containsKey(CACHE_CONTROL)) return null
                val marked = JsonArray(
                    content.dropLast(1) + JsonObject(last + (CACHE_CONTROL to EPHEMERAL))
                )
                JsonObject(this + ("content" to marked))
            }

            is JsonPrimitive -> {
                val text = content.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val block = buildJsonObject {
                    put("type", "text")
                    put("text", text)
                    put(CACHE_CONTROL, EPHEMERAL)
                }
                JsonObject(this + ("content" to JsonArray(listOf(block))))
            }

            else -> null
        }
    }
}

internal val AnthropicCacheControlPlugin = createClientPlugin("AnthropicCacheControl") {
    transformRequestBody { _, content, _ ->
        if (!PromptCacheSettings.isEnabled()) return@transformRequestBody null
        val body = content as? String ?: return@transformRequestBody null
        val injected = AnthropicCacheControlInjector.inject(body)
        if (injected == body) null else TextContent(injected, ContentType.Application.Json)
    }
}

internal fun HttpClient.installAnthropicPromptCache(): HttpClient = config {
    install(AnthropicCacheControlPlugin)
}
