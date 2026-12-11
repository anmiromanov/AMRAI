package com.amrai.agent

data class AgentUsageEvent(
    val usedTokens: Long,
    val sizeTokens: Long? = null,
    val costAmount: Double? = null,
    val costCurrency: String? = null,
    val cachedInputTokens: Long? = null,
    val cacheCreationTokens: Long? = null,
    val cacheReadTokens: Long? = null
)
