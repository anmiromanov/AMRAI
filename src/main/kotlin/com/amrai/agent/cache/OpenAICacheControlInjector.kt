package com.amrai.agent.cache

import com.amrai.agent.agentJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Adds `cache_control` breakpoints to an OpenAI-compatible chat-completions request so that
 * routers such as routerai.ru forward them to Anthropic/Gemini prompt caching.
 *
 * Breakpoints go on the system message, the last tool and the penultimate history message. The
 * current (last) message stays uncached so its dynamic tail is not written to the cache.
 * At most three breakpoints are produced, within Anthropic's limit of four.
 */
internal object OpenAICacheControlInjector {

    private const val CACHE_CONTROL = "cache_control"
    private const val ROLE = "role"
    private const val CONTENT = "content"
    private val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }

    fun inject(body: String): String {
        val root = runCatching { agentJson.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: return body
        val messages = root["messages"] as? JsonArray ?: return body

        val markedMessages = messages.withCacheControlOnSystemAndHistory()
        val tools = (root["tools"] as? JsonArray)?.withCacheControlOnLast()
        if (markedMessages === messages && tools == null) return body

        val updated = buildJsonObject {
            root.forEach { (key, value) ->
                when (key) {
                    "messages" -> put(key, markedMessages)
                    "tools" -> put(key, tools ?: value)
                    else -> put(key, value)
                }
            }
        }
        return updated.toString()
    }

    /** Marks the first system message and the penultimate history message. */
    private fun JsonArray.withCacheControlOnSystemAndHistory(): JsonArray {
        val systemIndex = indexOfFirst {
            (it as? JsonObject)?.role() == "system"
        }
        val historyIndex = (size - 2).takeIf { it >= 0 && it != systemIndex }
        if (systemIndex < 0 && historyIndex == null) return this

        var changed = false
        val updated = mapIndexed { index, element ->
            if (index != systemIndex && index != historyIndex) {
                element
            } else {
                val marked = (element as? JsonObject)?.withCacheControlOnContent()
                if (marked != null) changed = true
                marked ?: element
            }
        }
        return if (changed) JsonArray(updated) else this
    }

    private fun JsonArray.withCacheControlOnLast(): JsonArray? {
        val last = lastOrNull() as? JsonObject ?: return null
        if (last.containsKey(CACHE_CONTROL)) return null
        return JsonArray(dropLast(1) + JsonObject(last + (CACHE_CONTROL to EPHEMERAL)))
    }

    /**
     * Returns the message with `cache_control` on its last text block, or null when there is
     * nothing cacheable. A plain string content is wrapped into a single text block first.
     */
    private fun JsonObject.withCacheControlOnContent(): JsonObject? {
        return when (val content = this[CONTENT]) {
            is JsonArray -> {
                val last = content.lastOrNull() as? JsonObject ?: return null
                if (last.containsKey(CACHE_CONTROL)) return null
                val marked = JsonArray(
                    content.dropLast(1) + JsonObject(last + (CACHE_CONTROL to EPHEMERAL))
                )
                JsonObject(this + (CONTENT to marked))
            }

            is JsonPrimitive -> {
                val text = content.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
                val block = buildJsonObject {
                    put("type", "text")
                    put("text", text)
                    put(CACHE_CONTROL, EPHEMERAL)
                }
                JsonObject(this + (CONTENT to JsonArray(listOf(block))))
            }

            else -> null
        }
    }

    private fun JsonObject.role(): String? = (this[ROLE] as? JsonPrimitive)?.contentOrNull
}
