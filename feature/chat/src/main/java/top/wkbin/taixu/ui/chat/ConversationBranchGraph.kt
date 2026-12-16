package top.wkbin.taixu.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.wkbin.taixu.feature.chat.R
import top.wkbin.taixu.harness.session.BranchTreeNode
import top.wkbin.taixu.harness.session.ConversationBranchKind
import top.wkbin.taixu.ui.miuix.LocalSheetHeaderPadding
import top.wkbin.taixu.ui.miuix.ModalBottomSheet
import top.wkbin.taixu.ui.miuix.RuntimeTheme
import top.wkbin.taixu.ui.miuix.rememberModalBottomSheetState
import top.yukonga.miuix.kmp.basic.Text

/**
 * 手动分支树画布：节点=手动分支（根=主线/会话标题）；竖向从上到下布局。
 * 交互：单击选中、双击进入、长按菜单（重命名/新建子分支/转为新会话/删除）、拖拽平移、双指缩放。
 * 消息候选与子智能体不进入本图。
 */
@Composable
internal fun ConversationBranchGraphSheet(
    nodes: List<BranchTreeNode>,
    running: Boolean,
    onDismiss: () -> Unit,
    onSwitch: (String) -> Unit,
    onCreateChild: (String, String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onFork: (String, String) -> Unit,
    pendingUndo: top.wkbin.taixu.harness.session.DeletedBranchSnapshot? = null,
    onUndoDelete: () -> Unit = {},
) {
    val displayNodes = if (pendingUndo == null) nodes else nodes.filter { it.laneName != pendingUndo.lane.name }
    var selectedLane by rememberSaveable { mutableStateOf<String?>(null) }
    var menuLane by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<BranchNodeDialog?>(null) }
    val root = displayNodes.firstOrNull { it.kind == ConversationBranchKind.MAIN }
    val statsTemplate = stringResource(R.string.chat_branch_node_stats)
    val density = LocalDensity.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        title = stringResource(R.string.chat_branch_graph_title),
        forceHeaderProgressiveBlur = true,
        consumeHeaderPaddingInContent = true,
    ) {
        val headerPadding = LocalSheetHeaderPadding.current.calculateTopPadding()
        val sheetHeight = (headerPadding + branchGraphContentHeight(nodes, density) + 28.dp).coerceAtLeast(320.dp)
        Box(Modifier.fillMaxWidth().height(sheetHeight)) {
            Column(Modifier.fillMaxSize()) {
            if (displayNodes.isEmpty()) {
                Text(
                    stringResource(R.string.chat_no_branches),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = headerPadding + 20.dp, bottom = 20.dp),
                    color = RuntimeTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                BranchGraphViewport(
                    nodes = displayNodes,
                    statsTemplate = statsTemplate,
                    topInset = headerPadding,
                    selectedLane = selectedLane,
                    menuLane = menuLane,
                    running = running,
                    onSelect = { selectedLane = it },
                    onEnter = { lane ->
                        onSwitch(lane)
                        onDismiss()
                    },
                    onLongPress = { lane ->
                        selectedLane = lane
                        menuLane = lane
                    },
                    onMenuDismiss = { menuLane = null },
                    onRenameNode = { dialog = BranchNodeDialog.Rename(it.laneName, it.name) },
                    onCreateChildNode = { dialog = BranchNodeDialog.Child(it.laneName) },
                    onForkNode = { dialog = BranchNodeDialog.Fork(it.laneName, it.name) },
                    onDeleteNode = { dialog = BranchNodeDialog.Delete(it.laneName, it.name) },
                )
            }
            }
            if (pendingUndo != null) {
                Text(
                    stringResource(R.string.chat_branch_deleted) + " · " + stringResource(R.string.chat_branch_undo),
                    style = RuntimeTheme.typography.bodySmall,
                    color = RuntimeTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(RuntimeTheme.colorScheme.surface.copy(alpha = 0.92f))
                        .clickable(onClick = onUndoDelete)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }

    dialog?.let { active ->
        BranchNodeDialogHost(
            dialog = active,
            rootTitle = root?.name.orEmpty(),
            onDismiss = { dialog = null },
            onRename = { lane, name -> onRename(lane, name); dialog = null },
            onCreateChild = { parent, name -> onCreateChild(parent, name); dialog = null },
            onFork = { lane, title -> onFork(lane, title); dialog = null },
            onDelete = { lane -> onDelete(lane); dialog = null },
        )
    }
}
