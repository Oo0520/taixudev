package top.wkbin.taixu.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.wkbin.taixu.ui.components.RuntimeIcon
import top.wkbin.taixu.ui.components.RuntimeIconName
import top.wkbin.taixu.ui.miuix.RuntimeTheme
import top.wkbin.taixu.ui.miuix.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface

/**
 * "+" 附件弹窗：顶部附件宫格（相册图片 / 草图 / 文件），下方分段入口（扩展管理）。
 * 拍照/音视频暂不提供，需要时按格扩展。手动「压缩对话」已移到聊天页顶栏右侧工具栏。
 */
@Composable
internal fun ChatAttachSheet(
    onCamera: () -> Unit,
    onPickImage: () -> Unit,
    onSketch: () -> Unit,
    onPickFile: () -> Unit,
    onOpenSkillsMcp: () -> Unit,
    onDismiss: () -> Unit,
) {
    ChatBottomSheet(
        onDismissRequest = onDismiss,
        title = { Text("添加内容", fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 附件宫格
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AttachGridCell("拍照", RuntimeIconName.Camera, Modifier.weight(1f), onClick = onCamera)
                    AttachGridCell("图片", RuntimeIconName.Image, Modifier.weight(1f), onClick = onPickImage)
                    AttachGridCell("草图", RuntimeIconName.Edit, Modifier.weight(1f), onClick = onSketch)
                    AttachGridCell("文件", RuntimeIconName.Document, Modifier.weight(1f), onClick = onPickFile)
                }

                // 分段入口
                AttachListEntry(
                    icon = RuntimeIconName.Prompt,
                    title = "扩展管理",
                    subtitle = "技能与 MCP 工具挂载",
                    topCorner = 16.dp,
                    bottomCorner = 16.dp,
                    onClick = onOpenSkillsMcp,
                )
            }
        },
    )
}

@Composable
private fun AttachGridCell(
    label: String,
    icon: RuntimeIconName,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 84.dp),
        shape = RuntimeTheme.shapes.medium,
        color = RuntimeTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RuntimeIcon(icon, Modifier.size(24.dp), RuntimeTheme.colorScheme.onSurface)
            Text(
                label,
                style = RuntimeTheme.typography.labelMedium,
                color = RuntimeTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun AttachListEntry(
    icon: RuntimeIconName,
    title: String,
    subtitle: String,
    topCorner: Dp,
    bottomCorner: Dp,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .squircleSurface(
                RuntimeTheme.colorScheme.surfaceContainerHigh,
                topCorner, topCorner, bottomCorner, bottomCorner,
            )
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RuntimeIcon(icon, Modifier.size(20.dp), RuntimeTheme.colorScheme.onSurface)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title,
                    style = RuntimeTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = RuntimeTheme.colorScheme.onSurface,
                )
                Text(
                    subtitle,
                    style = RuntimeTheme.typography.labelSmall,
                    color = RuntimeTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
