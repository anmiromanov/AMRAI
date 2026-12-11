package com.amrai.agent.outline

import com.intellij.openapi.diagnostic.thisLogger
import kotlin.math.roundToInt

/**
 * Logs how many tokens an outline saves compared to the full file content.
 */
object TokenSavingsRecorder {
    private val logger = thisLogger()

    fun savingsPercent(fullTokens: Int, outlineTokens: Int): Int {
        if (fullTokens <= 0) return 0
        return ((fullTokens - outlineTokens) * 100.0 / fullTokens).roundToInt().coerceIn(0, 100)
    }

    fun record(filePath: String, fullTokens: Int, outlineTokens: Int) {
        if (fullTokens <= 0) return
        val percent = savingsPercent(fullTokens, outlineTokens)
        logger.debug("outline savings: $percent% ($fullTokens -> $outlineTokens) for $filePath")
    }
}
