package com.amrai.toolwindow.agent

import com.amrai.toolwindow.agent.ui.approval.ApprovalRuleFormatter
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test

class ApprovalRuleFormatterTest {

    @Test
    fun formatsWindowsPathRelativeToProject() {
        assertThat(ApprovalRuleFormatter.format("Write", "C:\\proj\\src\\Foo.kt", "C:\\proj"))
            .isEqualTo("Write(src/Foo.kt)")
    }

    @Test
    fun keepsBashCommandExactWithoutWildcard() {
        assertThat(ApprovalRuleFormatter.format("Bash", "git status", "/proj"))
            .isEqualTo("Bash(git status)")
    }

    @Test
    fun returnsNullWhenTargetIsEmpty() {
        assertThat(ApprovalRuleFormatter.format("Bash", "   ", "/proj")).isNull()
        assertThat(ApprovalRuleFormatter.format("Write", "", "/proj")).isNull()
        assertThat(ApprovalRuleFormatter.format(null, "git status", "/proj")).isNull()
    }
}
