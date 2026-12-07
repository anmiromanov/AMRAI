package com.amrai.settings.configuration

import ai.koog.prompt.executor.clients.openai.base.models.ReasoningEffort
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import com.amrai.CodeGPTBundle

/**
 * User-selectable reasoning effort shared by the agent providers that expose such a control.
 *
 * [DEFAULT] keeps the historical, provider-specific behaviour (medium for OpenAI and high for
 * DeepSeek). [OFF] means "do not request reasoning controls": OpenAI models receive no reasoning
 * config and DeepSeek thinking is explicitly disabled.
 */
enum class ReasoningEffortLevel(private val messageKey: String) {
    DEFAULT("configurationConfigurable.section.assistant.reasoningEffort.option.default"),
    OFF("configurationConfigurable.section.assistant.reasoningEffort.option.off"),
    LOW("configurationConfigurable.section.assistant.reasoningEffort.option.low"),
    MEDIUM("configurationConfigurable.section.assistant.reasoningEffort.option.medium"),
    HIGH("configurationConfigurable.section.assistant.reasoningEffort.option.high");

    fun displayName(): String = CodeGPTBundle.get(messageKey)

    fun compactDisplayName(): String = when (this) {
        DEFAULT -> CodeGPTBundle.get("reasoningEffort.control.option.default")
        else -> displayName()
    }

    /**
     * Maps this level to an OpenAI effort. Returns `null` when no reasoning parameter should be
     * sent at all.
     */
    fun toOpenAIReasoningEffort(providerDefault: ReasoningEffort): ReasoningEffort? = when (this) {
        DEFAULT -> providerDefault
        OFF -> null
        LOW -> ReasoningEffort.LOW
        MEDIUM -> ReasoningEffort.MEDIUM
        HIGH -> ReasoningEffort.HIGH
    }

    /**
     * Maps this level to a DeepSeek `reasoning_effort` value. Returns `null` when reasoning must be
     * disabled or the parameter must not be sent.
     */
    fun toDeepSeekReasoningEffort(providerDefault: String): String? = when (this) {
        DEFAULT -> providerDefault
        OFF -> null
        LOW -> "low"
        MEDIUM -> "medium"
        HIGH -> "high"
    }
}

internal object ReasoningEffortDefaults {
    val OPENAI = ReasoningEffort.MEDIUM
    const val DEEPSEEK = "high"
}

/**
 * Reads the configured reasoning level. Falls back to the safe default when the settings service
 * is not available (for example in a plain unit test).
 */
internal fun resolveReasoningEffortLevel(): ReasoningEffortLevel =
    runCatching { ConfigurationSettings.getState().reasoningEffort }
        .getOrNull()
        ?: AgentConfigurationDefaults.DEFAULT_REASONING_EFFORT

/**
 * Some OpenAI-compatible endpoints do not report capabilities. Known reasoning model families are
 * detected by id so the reasoning parameter is still sent for them.
 */
internal fun LLModel.supportsExplicitReasoning(): Boolean {
    if (supports(LLMCapability.Thinking)) return true
    val modelId = id.lowercase()
    return modelId.startsWith("gpt-5") ||
        modelId.startsWith("o1") ||
        modelId.startsWith("o3") ||
        modelId.startsWith("o4")
}
