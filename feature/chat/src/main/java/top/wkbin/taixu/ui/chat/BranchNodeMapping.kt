package top.wkbin.taixu.ui.chat

import top.wkbin.taixu.harness.session.BranchTreeNode
import top.wkbin.taixu.harness.session.ConversationBranch
import top.wkbin.taixu.harness.session.ConversationBranchKind
import top.wkbin.taixu.harness.session.SessionTreeStore

/** 分支树当前节点 → 顶栏展示用模型（id/laneName 为会话 id，仅用于展示，不参与 lane 切换）。 */
internal fun BranchTreeNode.toConversationBranch(): ConversationBranch = ConversationBranch(
    id = laneName,
    name = name,
    laneName = laneName.takeIf { it != SessionTreeStore.MAIN_LANE },
    leafId = leafId,
    depth = messageCount,
    preview = "",
    updatedAt = updatedAt,
    kind = if (laneName == SessionTreeStore.MAIN_LANE) ConversationBranchKind.MAIN else ConversationBranchKind.BRANCH,
    isCurrent = true,
    isBusy = isBusy,
    faulted = faulted,
    toolCallCount = toolCallCount,
)
