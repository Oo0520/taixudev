package top.wkbin.taixu.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.wkbin.taixu.harness.session.BranchTreeNode
import top.wkbin.taixu.harness.session.ConversationBranchKind
import top.wkbin.taixu.harness.session.ConversationBranchTreeService
import top.wkbin.taixu.ui.miuix.RuntimeTheme

@Composable
internal fun BranchGraphCanvas(
    nodes: List<BranchTreeNode>,
    layout: BranchGraphLayout,
    scale: Float,
    offset: Offset,
    selectedLane: String?,
    statsTemplate: String,
) {
    val textMeasurer = rememberTextMeasurer()
    val primary = RuntimeTheme.colorScheme.primary
    val onPrimary = RuntimeTheme.colorScheme.onPrimary
    val surface = RuntimeTheme.colorScheme.surface
    val messageColor = RuntimeTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.86f)
    val onSurface = RuntimeTheme.colorScheme.onSurface
    val onSurfaceVariant = RuntimeTheme.colorScheme.onSurfaceVariant
    val tertiary = RuntimeTheme.colorScheme.tertiary
    val secondary = RuntimeTheme.colorScheme.secondary
    val error = RuntimeTheme.colorScheme.error
    val statsById = remember(nodes, statsTemplate) {
        nodes.associate { it.laneName to statsTemplate.format(it.messageCount, it.toolCallCount) }
    }
    val childCount = remember(nodes) {
        nodes.groupingBy { it.parentName ?: "" }.eachCount()
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        withTransform({
            translate(offset.x, offset.y)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            val nodeW = layout.nodeWidth
            val nodeH = layout.nodeHeight
            val edgeColor = onSurfaceVariant.copy(alpha = 0.5f)
            nodes.forEach { node ->
                val parentName = node.parentName ?: return@forEach
                val from = layout.positions[parentName] ?: return@forEach
                val to = layout.positions[node.laneName] ?: return@forEach
                val start = Offset(from.x + nodeW / 2f, from.y + nodeH)
                val end = Offset(to.x + nodeW / 2f, to.y)
                val midY = (start.y + end.y) / 2f
                val path = Path().apply {
                    moveTo(start.x, start.y)
                    cubicTo(start.x, midY, end.x, midY, end.x, end.y)
                }
                drawPath(path, edgeColor, style = Stroke(width = 2.dp.toPx()))
                if ((childCount[parentName] ?: 0) > 1) {
                    drawCircle(edgeColor, radius = 3.dp.toPx(), center = start)
                }
            }
            nodes.forEach { node ->
                val origin = layout.positions[node.laneName] ?: return@forEach
                val selected = node.laneName == selectedLane
                val isMain = node.kind == ConversationBranchKind.MAIN
                val fill = when {
                    node.isBusy -> tertiary.copy(alpha = 0.92f)
                    node.faulted -> error.copy(alpha = 0.88f)
                    node.isCurrent -> primary
                    else -> surface
                }
                val outline = when {
                    selected -> primary
                    node.isCurrent -> primary
                    else -> onSurfaceVariant.copy(alpha = 0.35f)
                }
                val outlineWidth = when {
                    selected -> 3.dp.toPx()
                    node.isCurrent -> 2.dp.toPx()
                    else -> 1.2f.dp.toPx()
                }
                drawRoundRect(
                    color = fill,
                    topLeft = origin,
                    size = Size(nodeW, nodeH),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                )
                drawRoundRect(
                    color = outline,
                    topLeft = origin,
                    size = Size(nodeW, nodeH),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                    style = Stroke(width = outlineWidth),
                )
                val light = node.isBusy || node.faulted || node.isCurrent
                val nameColor = if (light) onPrimary else onSurface
                val statsColor = if (light) onPrimary.copy(alpha = 0.85f) else onSurfaceVariant
                val badgeColor = if (light) onPrimary.copy(alpha = 0.92f) else onSurfaceVariant
                val badges = buildList {
                    if (isMain) add("主线")
                    if (node.isCurrent) add("当前")
                    if (node.isBusy) add("运行中")
                    if (node.faulted) add("异常")
                }.joinToString(" · ")
                val badgeLayout = if (badges.isNotEmpty()) {
                    textMeasurer.measure(
                        text = badges,
                        style = TextStyle(fontSize = 9.sp, color = badgeColor),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = (nodeW - 20.dp.toPx()).toInt()),
                    )
                } else null
                val nameMaxWidth = (nodeW - 20.dp.toPx() - (badgeLayout?.size?.width ?: 0) - 6.dp.toPx())
                    .coerceAtLeast(24.dp.toPx()).toInt()
                val nameLayout = textMeasurer.measure(
                    text = node.name.ifBlank { ConversationBranchTreeService.DEFAULT_BRANCH_NAME },
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = nameColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = nameMaxWidth),
                )
                drawText(nameLayout, topLeft = Offset(origin.x + 12.dp.toPx(), origin.y + 10.dp.toPx()))
                if (badgeLayout != null) {
                    drawText(
                        badgeLayout,
                        topLeft = Offset(
                            origin.x + nodeW - 10.dp.toPx() - badgeLayout.size.width,
                            origin.y + 12.dp.toPx(),
                        ),
                    )
                }
                val msgLayout = textMeasurer.measure(
                    text = node.lastUserMessage.ifBlank { "（暂无用户消息）" },
                    style = TextStyle(fontSize = 10.sp, color = messageColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = (nodeW - 24.dp.toPx()).toInt()),
                )
                drawText(msgLayout, topLeft = Offset(origin.x + 12.dp.toPx(), origin.y + 31.dp.toPx()))
                val statsLayout = textMeasurer.measure(
                    text = statsById[node.laneName].orEmpty(),
                    style = TextStyle(fontSize = 10.sp, color = statsColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = (nodeW - 24.dp.toPx()).toInt()),
                )
                drawText(statsLayout, topLeft = Offset(origin.x + 12.dp.toPx(), origin.y + 52.dp.toPx()))
            }
        }
    }
}
