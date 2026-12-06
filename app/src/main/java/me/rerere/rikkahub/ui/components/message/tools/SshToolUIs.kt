package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.rikkahub.data.ai.tools.SSH_EXEC_TOOL
import me.rerere.rikkahub.data.ai.tools.SSH_LIST_CONNECTIONS_TOOL
import me.rerere.rikkahub.data.ai.tools.isExtremelyDangerousSshCommand
import me.rerere.rikkahub.data.repository.SshConnectionRepository
import me.rerere.rikkahub.data.ssh.SshConnectionInfo
import me.rerere.rikkahub.ui.components.richtext.HighlightCodeBlock
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.ui.components.FormItem
import me.rerere.ui.richtext.DiffAddedColor
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private const val TITLE_MAX_CHARS = 40
private const val SUMMARY_MAX_LINES = 8

private val EXCEPTION_PREFIX_REGEX = Regex("""^\[[^\]]+]\s*""")

internal sealed interface SshExecResultState {
    data class Denied(val reason: String) : SshExecResultState
    data object Cancelled : SshExecResultState
    data class Error(val displayMessage: String, val detail: String) : SshExecResultState
    data object Timeout : SshExecResultState
    data object Interrupted : SshExecResultState
    data class Completed(val exitCode: Int?) : SshExecResultState
}

internal fun resolveSshExecResultState(
    approvalState: ToolApprovalState,
    content: JsonElement,
): SshExecResultState {
    if (approvalState is ToolApprovalState.Denied) {
        return SshExecResultState.Denied(approvalState.reason)
    }
    val status = content.getStringContent("status")
    val rawError = content.getStringContent("error")?.trim().orEmpty()
    if (status == "cancelled") {
        return SshExecResultState.Cancelled
    }
    if (rawError.isNotEmpty()) {
        val cleaned = extractSshErrorHeadline(rawError)
        return SshExecResultState.Error(
            displayMessage = formatSshToolError(rawError),
            detail = cleaned,
        )
    }
    val timedOut = content.jsonObjectOrNull?.get("timedOut")?.jsonPrimitiveOrNull?.booleanOrNull == true
    if (status == "timeout" || timedOut) {
        return SshExecResultState.Timeout
    }
    if (status == "interrupted") {
        return SshExecResultState.Interrupted
    }
    val exitCode = content.jsonObjectOrNull?.get("exitCode")?.jsonPrimitiveOrNull?.intOrNull
    return SshExecResultState.Completed(exitCode)
}

internal fun extractSshErrorHeadline(raw: String): String {
    val firstLine = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    return firstLine.replaceFirst(EXCEPTION_PREFIX_REGEX, "").trim()
}

internal fun formatSshToolError(raw: String): String {
    val headline = extractSshErrorHeadline(raw)
    if (headline.isEmpty()) return "SSH 执行失败"
    val lower = headline.lowercase()
    return when {
        "not authorized" in lower -> "当前会话未授权该服务器，请在输入框「+ → SSH」中勾选"
        "not found" in lower -> "服务器不存在或已被删除"
        "changed since it was listed" in lower -> "服务器配置已变更，需要重新获取服务器列表"
        "not trusted" in lower -> "尚未信任该服务器指纹，请到扩展 → SSH 中确认指纹"
        "authentication failed" in lower || "sshauthexception" in lower ->
            "SSH 登录认证失败，请检查用户名、密码或私钥"
        "host key mismatch" in lower || "sshhostkeymismatchexception" in lower ->
            "服务器指纹与已信任的不一致，请到扩展 → SSH 中重新确认指纹"
        "cannot reach server" in lower || "sshconnectexception" in lower ->
            "无法连接服务器，请检查主机地址、端口和网络"
        "failed to load ssh connection" in lower -> "读取本机 SSH 配置失败"
        "generation cancelled by user" in lower -> "命令在执行完成前已取消"
        else -> headline
    }
}

object SshListConnectionsToolUI : ToolUIRenderer {
    override val toolName: String = SSH_LIST_CONNECTIONS_TOOL

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.CloudServer

    @Composable
    override fun title(context: ToolUIContext): String = "SSH 服务器"

    override fun hasSummary(context: ToolUIContext): Boolean =
        context.content?.jsonObjectOrNull?.get("connections") != null ||
            !context.content.getStringContent("error").isNullOrBlank()

    @Composable
    override fun Summary(context: ToolUIContext) {
        val rawError = context.content.getStringContent("error")?.trim().orEmpty()
        if (rawError.isNotEmpty()) {
            Text(
                text = remember(rawError) { formatSshToolError(rawError) },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            return
        }
        val names = remember(context.content) {
            context.content?.jsonObjectOrNull
                ?.get("connections")
                ?.let { runCatching { it.jsonArray }.getOrNull() }
                ?.mapNotNull { it.getStringContent("name") }
                .orEmpty()
        }
        Text(
            text = if (names.isEmpty()) "无已授权服务器" else names.joinToString(", "),
            style = MaterialTheme.typography.labelSmall,
            color = if (names.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

object SshExecToolUI : ToolUIRenderer {
    override val toolName: String = SSH_EXEC_TOOL

    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.ComputerTerminal01

    @Composable
    override fun title(context: ToolUIContext): String {
        val command = context.arguments.getStringContent("command") ?: return "SSH 远程执行"
        val preview = command.replace("\n", " ").trim()
        if (preview.isEmpty()) return "SSH 远程执行"
        val truncated = if (preview.length > TITLE_MAX_CHARS) preview.take(TITLE_MAX_CHARS) + "…" else preview
        return "SSH: $truncated"
    }

    override fun hasSummary(context: ToolUIContext): Boolean =
        context.content != null ||
            context.tool.isPending ||
            !context.arguments.getStringContent("command").isNullOrBlank() ||
            !context.arguments.getStringContent("connectionId").isNullOrBlank()

    @Composable
    override fun Summary(context: ToolUIContext) {
        val content = context.content
        if (content != null) {
            val resultState = remember(context.tool.approvalState, content) {
                resolveSshExecResultState(context.tool.approvalState, content)
            }
            when (resultState) {
                is SshExecResultState.Denied -> {
                    // ChatMessageToolStep 会在下方统一显示拒绝原因，这里不再误报“退出码 ?”
                }

                SshExecResultState.Cancelled -> {
                    Text(
                        text = "已取消",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is SshExecResultState.Error -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "执行失败",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = resultState.displayMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                is SshExecResultState.Timeout,
                is SshExecResultState.Interrupted,
                is SshExecResultState.Completed -> {
                    val combined = remember(content) {
                        listOf(content.getStringContent("stdout"), content.getStringContent("stderr"))
                            .filterNot { it.isNullOrBlank() }
                            .joinToString("\n")
                            .trim()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SshResultStatus(resultState, MaterialTheme.typography.labelSmall)
                        if (combined.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                    .shimmer(isLoading = context.loading),
                            ) {
                                Text(
                                    text = combined.lineSequence().take(SUMMARY_MAX_LINES).joinToString("\n"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    maxLines = SUMMARY_MAX_LINES,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else if (resultState is SshExecResultState.Completed) {
                            Text(
                                text = "（无输出）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } else {
            val connectionId = context.arguments.getStringContent("connectionId")
            val (connection, connectionsLoaded) = rememberSshConnectionState(connectionId)
            val revision = context.arguments.getStringContent("connectionRevision")
            val command = context.arguments.getStringContent("command").orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (connection != null || (connectionId != null && connectionsLoaded)) {
                    SshLiveTargetLine(connection, revision, MaterialTheme.typography.labelSmall)
                }
                if (context.tool.isPending) {
                    SshApprovalReason(
                        dangerous = remember(command) { isExtremelyDangerousSshCommand(command) },
                        autoApprove = connection?.autoApproveCommands == true,
                    )
                } else if (context.loading && context.tool.startedAt != null) {
                    Text(
                        text = "正在远程执行…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (command.isNotBlank()) {
                    Text(
                        text = "目录：${context.arguments.getStringContent("cwd") ?: "服务器默认目录"} · " +
                            "超时：${context.arguments.getStringContent("timeoutSeconds") ?: "30"} 秒",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = command,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val connectionId = context.arguments.getStringContent("connectionId")
        val revision = context.arguments.getStringContent("connectionRevision")
        val (connection, connectionsLoaded) = rememberSshConnectionState(connectionId)
        val command = context.arguments.getStringContent("command").orEmpty()
        val cwd = context.arguments.getStringContent("cwd")
        val timeout = context.arguments.getStringContent("timeoutSeconds")
        val content = context.content
        val resultState = remember(context.tool.approvalState, content) {
            content?.let { resolveSshExecResultState(context.tool.approvalState, it) }
        }

        Column(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "SSH 远程执行",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (resultState != null) {
                    SshResultStatus(resultState, MaterialTheme.typography.labelMedium)
                }
            }

            FormItem(label = { Text("连接") }) {
                if (content != null) {
                    SshExecutedTargetLine(
                        recordedName = content.getStringContent("connectionName"),
                        connection = connection,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else if (connection != null || (connectionId != null && connectionsLoaded)) {
                    SshLiveTargetLine(connection, revision, MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        text = "正在读取服务器信息…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (command.isNotBlank()) {
                FormItem(label = { Text("命令") }) {
                    HighlightCodeBlock(
                        code = buildString {
                            if (!cwd.isNullOrBlank()) appendLine("# cwd: $cwd")
                            if (!timeout.isNullOrBlank()) appendLine("# timeout: ${timeout}s")
                            append(command)
                        },
                        language = "bash",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (content != null && resultState != null) {
                when (resultState) {
                    is SshExecResultState.Denied -> {
                        Text(
                            text = if (resultState.reason.isNotBlank()) {
                                "已拒绝执行：${resultState.reason}"
                            } else {
                                "已拒绝执行"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    SshExecResultState.Cancelled -> {
                        Text(
                            text = "命令在执行完成前已取消",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is SshExecResultState.Error -> {
                        Text(
                            text = "错误信息",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = resultState.displayMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (resultState.detail.isNotBlank() && resultState.detail != resultState.displayMessage) {
                            HighlightCodeBlock(
                                code = resultState.detail,
                                language = "plaintext",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    is SshExecResultState.Timeout,
                    is SshExecResultState.Interrupted,
                    is SshExecResultState.Completed -> {
                        val truncated =
                            content.jsonObjectOrNull?.get("truncated")?.jsonPrimitiveOrNull?.booleanOrNull == true
                        if (resultState is SshExecResultState.Timeout) {
                            Text(
                                text = "命令执行超时，已断开本地连接；远程进程可能仍在运行。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (resultState is SshExecResultState.Interrupted) {
                            Text(
                                text = "连接在收到远程退出状态前中断，不确定命令是否执行完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (truncated) {
                            Text(
                                text = "输出超过上限，仅保留末尾部分。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val stdout = content.getStringContent("stdout").orEmpty()
                        val stderr = content.getStringContent("stderr").orEmpty()
                        if (stdout.isNotEmpty()) {
                            Text(text = "stdout", style = MaterialTheme.typography.labelMedium)
                            HighlightCodeBlock(
                                code = stdout,
                                language = "plaintext",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (stderr.isNotEmpty()) {
                            Text(
                                text = "stderr",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            HighlightCodeBlock(
                                code = stderr,
                                language = "plaintext",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (stdout.isEmpty() && stderr.isEmpty()) {
                            Text(
                                text = "（无输出）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SshApprovalReason(dangerous: Boolean, autoApprove: Boolean) {
    when {
        dangerous -> Text(
            text = if (autoApprove) {
                "这条命令可能删除数据、格式化磁盘或关机重启，即使开了免确认也需要你确认"
            } else {
                "注意：这条命令可能删除数据、格式化磁盘或关机重启"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )

        !autoApprove -> Text(
            text = "这台服务器设置为每条命令都要确认",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SshLiveTargetLine(
    connection: SshConnectionInfo?,
    expectedRevision: String?,
    style: androidx.compose.ui.text.TextStyle,
) {
    when {
        connection == null -> Text(
            text = "服务器不存在（可能已删除）",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        expectedRevision != null && connection.revision != expectedRevision -> Text(
            text = "${connection.name} — ${connection.username}@${connection.host}:${connection.port} " +
                "（服务器信息已修改，这次调用会被拒绝）",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        else -> Text(
            text = "${connection.name} — ${connection.username}@${connection.host}:${connection.port}",
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SshExecutedTargetLine(
    recordedName: String?,
    connection: SshConnectionInfo?,
    style: androidx.compose.ui.text.TextStyle,
) {
    val label = when {
        !recordedName.isNullOrBlank() && connection != null ->
            "$recordedName — ${connection.username}@${connection.host}:${connection.port}"
        !recordedName.isNullOrBlank() -> recordedName
        connection != null ->
            "${connection.name} — ${connection.username}@${connection.host}:${connection.port}"
        else -> "未知服务器（可能已删除）"
    }
    Text(
        text = label,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun rememberSshConnectionState(connectionId: String?): Pair<SshConnectionInfo?, Boolean> {
    val repository: SshConnectionRepository = koinInject()
    val connections by repository.listFlow().collectAsState()
    val loaded by repository.isLoaded.collectAsState()
    val id = remember(connectionId) { connectionId?.let { runCatching { Uuid.parse(it) }.getOrNull() } }
    val connection = remember(connections, id) { connections.firstOrNull { it.id == id } }
    return connection to loaded
}

@Composable
private fun SshResultStatus(state: SshExecResultState, style: androidx.compose.ui.text.TextStyle) {
    when (state) {
        is SshExecResultState.Denied -> Text(
            text = "已拒绝",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        SshExecResultState.Cancelled -> Text(
            text = "已取消",
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        is SshExecResultState.Error -> Text(
            text = "执行失败",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        SshExecResultState.Timeout -> Text(
            text = "超时（远程命令可能还在运行）",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        SshExecResultState.Interrupted -> Text(
            text = "连接中断（不确定命令是否执行完）",
            style = style,
            color = MaterialTheme.colorScheme.error,
        )

        is SshExecResultState.Completed -> {
            val ok = state.exitCode == 0
            Text(
                text = "退出码 ${state.exitCode?.toString() ?: "?"}",
                style = style,
                color = if (ok) DiffAddedColor else MaterialTheme.colorScheme.error,
            )
        }
    }
}
