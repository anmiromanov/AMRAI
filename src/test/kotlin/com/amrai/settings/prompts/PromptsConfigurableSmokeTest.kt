package com.amrai.settings.prompts

import testsupport.IntegrationTest

class PromptsConfigurableSmokeTest : IntegrationTest() {
    fun testCreateComponentAndLoadPrompts() {
        val configurable = PromptsConfigurable()
        try {
            val component = configurable.createComponent()
            assertNotNull(component)

            configurable.reset()
        } finally {
            configurable.dispose()
        }
    }
}
