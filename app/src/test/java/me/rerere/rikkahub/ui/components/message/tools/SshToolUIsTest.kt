package me.rerere.rikkahub.ui.components.message.tools

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.ToolApprovalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshToolUIsTest {

    @Test
    fun `denied approval resolves to Denied instead of exit code`() {
        val content = buildJsonObject {
            put("error", "Tool execution denied by user. Reason: dangerous")
        }
        val state = resolveSshExecResultState(ToolApprovalState.Denied("dangerous"), content)
        assertEquals(SshExecResultState.Denied("dangerous"), state)
    }

    @Test
    fun `cancelled tool output resolves to Cancelled`() {
        val content = buildJsonObject {
            put("status", "cancelled")
            put("error", "Generation cancelled by user before tool execution completed.")
        }
        val state = resolveSshExecResultState(ToolApprovalState.Approved, content)
        assertEquals(SshExecResultState.Cancelled, state)
    }

    @Test
    fun `error JSON strips exception class and stacktrace and formats cleanly`() {
        val raw = "[me.rerere.rikkahub.data.ai.tools.SshToolException] " +
            "connection is not authorized for this conversation\n" +
            "\tat me.rerere.rikkahub.data.ai.tools.SshToolsKt.execute(SshTools.kt:255)"
        val content = buildJsonObject {
            put("error", raw)
        }
        val state = resolveSshExecResultState(ToolApprovalState.Approved, content)
        assertTrue(state is SshExecResultState.Error)
        val err = state as SshExecResultState.Error
        assertTrue(err.displayMessage.contains("未授权"))
        assertFalse(err.displayMessage.contains("SshToolException"))
        assertFalse(err.detail.contains("\n"))
        assertEquals("connection is not authorized for this conversation", err.detail)
    }

    @Test
    fun `completed result parses numeric exitCode and treats JsonNull as null`() {
        val ok = resolveSshExecResultState(
            ToolApprovalState.Auto,
            buildJsonObject {
                put("status", "completed")
                put("exitCode", 0)
                put("stdout", "hello")
            },
        )
        assertEquals(SshExecResultState.Completed(0), ok)

        val nullExit = resolveSshExecResultState(
            ToolApprovalState.Auto,
            buildJsonObject {
                put("status", "completed")
                put("exitCode", JsonNull)
            },
        )
        assertTrue(nullExit is SshExecResultState.Completed)
        assertNull((nullExit as SshExecResultState.Completed).exitCode)
    }

    @Test
    fun `timeout and interrupted statuses resolve distinctly`() {
        val timeout = resolveSshExecResultState(
            ToolApprovalState.Auto,
            buildJsonObject {
                put("status", "timeout")
                put("exitCode", JsonNull)
                put("timedOut", true)
            },
        )
        assertEquals(SshExecResultState.Timeout, timeout)

        val interrupted = resolveSshExecResultState(
            ToolApprovalState.Auto,
            buildJsonObject {
                put("status", "interrupted")
                put("exitCode", JsonNull)
            },
        )
        assertEquals(SshExecResultState.Interrupted, interrupted)
    }
}
