package com.amrai.ui.components

import java.text.NumberFormat
import java.util.Locale
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class TokenUsageCounterPanelTest {

    private val numberFormat = NumberFormat.getNumberInstance(Locale.US)

    @Test
    fun shouldRenderNumericPromptAndLimitInsteadOfPercentageOnly() {
        val label = TokenUsageCounterPanel.formatUsageLabel(
            usedTokens = 12_345,
            limitTokens = 120_000,
            percentageLeft = 90,
            numberFormat = numberFormat
        )

        assertThat(label)
            .contains("12,345")
            .contains("120,000")
            .contains("(90% left)")
    }

    @Test
    fun shouldRenderZeroUsageNumerically() {
        val label = TokenUsageCounterPanel.formatUsageLabel(
            usedTokens = 0,
            limitTokens = 128_000,
            percentageLeft = 100,
            numberFormat = numberFormat
        )

        assertThat(label)
            .startsWith("0 / 128,000 tokens")
            .contains("(100% left)")
    }
}
