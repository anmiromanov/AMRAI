package com.amrai.agent.strategy

import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import com.amrai.agent.clients.isDeepSeekReasonerModel

/** DeepSeek's non-reasoning model used to summarize history without paying for thinking tokens. */
internal const val DEEPSEEK_CHAT_MODEL = "deepseek-chat"

/**
 * Model used to produce the TL;DR summary of the history, or `null` to keep the agent model.
 *
 * The configured model id wins, but it is sent through the agent's own client, so it must belong
 * to the same provider (e.g. another model id on the same custom endpoint). DeepSeek reasoning
 * models fall back to `deepseek-chat`; other providers keep the agent model unless configured.
 */
internal fun resolveHistoryCompressionModel(
    agentModel: LLModel,
    configuredModelId: String?,
): LLModel? {
    val configured = configuredModelId?.trim()?.takeIf { it.isNotEmpty() && it != agentModel.id }
    if (configured != null) {
        return agentModel.copy(id = configured)
    }
    if (agentModel.provider == LLMProvider.DeepSeek && isDeepSeekReasonerModel(agentModel.id)) {
        return agentModel.copy(id = DEEPSEEK_CHAT_MODEL)
    }
    return null
}
