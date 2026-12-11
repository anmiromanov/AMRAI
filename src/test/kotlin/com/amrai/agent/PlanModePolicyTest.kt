package com.amrai.agent

import com.amrai.agent.plan.PlanModePolicy
import com.amrai.agent.tools.ToolPermissionDeniedException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PlanModePolicyTest {

    @ParameterizedTest
    @ValueSource(strings = ["Read", "IntelliJSearch", "Diagnostics", "TodoWrite"])
    fun `read-only tools are allowed`(toolName: String) {
        val tool = requireNotNull(ToolName.fromString(toolName))

        assertThat(PlanModePolicy.isToolAllowed(tool)).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["Write", "Edit", "ExecuteRunConfiguration", "Breakpoint", "DebugSessionControl"])
    fun `mutating tools are blocked`(toolName: String) {
        val tool = requireNotNull(ToolName.fromString(toolName))

        assertThat(PlanModePolicy.isToolAllowed(tool)).isFalse()
        assertThatThrownBy { PlanModePolicy.assertAllowed(toolName, null) }
            .isInstanceOf(ToolPermissionDeniedException::class.java)
            .hasMessageContaining("Blocked by Plan Mode")
    }

    @ParameterizedTest
    @ValueSource(strings = ["git status", "git diff", "git log", "git show", "ls", "rg foo"])
    fun `read-only shell commands are allowed`(command: String) {
        assertThat(PlanModePolicy.isCommandAllowed(command)).isTrue()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "rm -rf build",
            "mv a b",
            "sed -i 's/a/b/' file",
            "git push",
            "echo x > f",
            "find . -delete",
            "cat file | rm",
            "sudo ls",
            "kill 123",
            "chmod 777 file",
        ]
    )
    fun `mutating shell commands are blocked`(command: String) {
        assertThat(PlanModePolicy.isCommandAllowed(command)).isFalse()
    }

    @Test
    fun `plan mode allows Task because subagents are forced read-only`() {
        assertThat(PlanModePolicy.isToolAllowed(ToolName.TASK)).isTrue()
        assertThatCode { PlanModePolicy.assertAllowed(ToolName.TASK.id, null) }
            .doesNotThrowAnyException()
    }
}
