package com.amrai.agent

import com.amrai.settings.agents.SubagentDefaults
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AgentTypeTest {

    @Test
    fun `fromString resolves plan`() {
        assertThat(AgentType.fromString("plan")).isEqualTo(AgentType.PLAN)
    }

    @Test
    fun `fromString normalizes case and whitespace`() {
        assertThat(AgentType.fromString("PLAN")).isEqualTo(AgentType.PLAN)
        assertThat(AgentType.fromString(" plan ")).isEqualTo(AgentType.PLAN)
    }

    @Test
    fun `fromString rejects unknown type and lists valid types`() {
        assertThatThrownBy { AgentType.fromString("unknown") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("general-purpose")
            .hasMessageContaining("explore")
            .hasMessageContaining("plan")
    }

    @Test
    fun `plan has no built-in subagent profile`() {
        assertThat(SubagentDefaults.builtInIdFor(AgentType.PLAN)).isNull()
    }
}
