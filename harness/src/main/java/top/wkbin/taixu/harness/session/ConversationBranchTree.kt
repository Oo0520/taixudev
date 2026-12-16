package top.wkbin.taixu.harness.session

import java.util.UUID
import kotlinx.coroutines.flow.first
import top.wkbin.taixu.core.database.HarnessLaneEntity
import top.wkbin.taixu.core.database.HarnessRuntimeRepository

/** 分支树画布节点：一个手动分支（或根 main）为一个节点。 */
data class BranchTreeNode(
    val laneName: String,
    /** 画布显示名（对话名）；根节点为会话标题。 */
    val name: String,
    /** 父分支 lane 名；根节点为 null。 */
    val parentName: String?,
    val kind: ConversationBranchKind,
    val leafId: String?,
    val isCurrent: Boolean,
    val isBusy: Boolean,
    val faulted: Boolean,
    /** 当前分支路径上的消息条目数（entryType=message）。 */
    val messageCount: Int,
    /** 当前分支路径上的工具调用数（customType=tool_call）。 */
    val toolCallCount: Int,
    val updatedAt: Long,
)

/**
 * 会话分支树与游标寄存（活动分支设计）。
 *
 * 约定：`main` lane 的 leafId 永远指向**当前活动分支**的最新叶；其余分支 lane 的 leafId
 * 保存各自寄存游标；activeLaneName 不是 main 时，主线原游标寄存于会话级 mainParkedLeafId。
 * 这样所有既有主 lane 路径（合并、压缩、审批、队列）无需改动即可跟随活动分支。
 */
class ConversationBranchTreeService(
    private val repository: HarnessRuntimeRepository,
    private val treeStore: SessionTreeStore,
) {
    suspend fun activeLaneName(sessionId: String): String {
        val active = repository.sessionBranchCursor(sessionId).activeLaneName
        if (active == SessionTreeStore.MAIN_LANE) return active
        val lanes = repository.observeLanes(sessionId).first()
        return active.takeIf { name -> lanes.any { it.name == name && it.name.startsWith(BRANCH_PREFIX) } }
            ?: SessionTreeStore.MAIN_LANE
    }

    suspend fun tree(sessionId: String, sessionTitle: String): List<BranchTreeNode> {
        val lanes = repository.observeLanes(sessionId).first()
        val cursor = repository.sessionBranchCursor(sessionId)
        val main = lanes.firstOrNull { it.name == SessionTreeStore.MAIN_LANE }
        val validNames = lanes.mapTo(mutableSetOf()) { it.name }
        val active = cursor.activeLaneName.takeIf { it == SessionTreeStore.MAIN_LANE || it in validNames }
            ?: SessionTreeStore.MAIN_LANE
        val headers = repository.listEntryHeaders(sessionId)
        val headerMap = headers.associateBy { it.id }

        fun nodeFor(
            lane: HarnessLaneEntity?,
            laneName: String,
            displayName: String,
            parentName: String?,
            leafId: String?,
            updatedAt: Long,
        ): BranchTreeNode {
            val path = if (leafId == null) emptyList() else BranchHeaderTree.buildPath(leafId, headerMap)
            return BranchTreeNode(
                laneName = laneName,
                name = displayName,
                parentName = parentName,
                kind = if (laneName == SessionTreeStore.MAIN_LANE) ConversationBranchKind.MAIN else ConversationBranchKind.BRANCH,
                leafId = leafId,
                isCurrent = laneName == active,
                isBusy = lane?.currentOperationId != null || (laneName == active && main?.currentOperationId != null),
                faulted = lane?.faulted == true,
                messageCount = path.count { it.entryType == "message" },
                toolCallCount = path.count { it.customType == "tool_call" },
                updatedAt = path.lastOrNull()?.createdAt ?: updatedAt,
            )
        }

        val result = ArrayList<BranchTreeNode>()
        val mainLeaf = if (active == SessionTreeStore.MAIN_LANE) main?.leafId else cursor.mainParkedLeafId
        result += nodeFor(
            lane = main,
            laneName = SessionTreeStore.MAIN_LANE,
            displayName = sessionTitle.trim().ifBlank { "主线" },
            parentName = null,
            leafId = mainLeaf,
            updatedAt = main?.updatedAt ?: 0L,
        )

        lanes.filter { it.name.startsWith(BRANCH_PREFIX) }
            .sortedByDescending { it.updatedAt }
            .forEach { lane ->
                val effectiveLeaf = if (lane.name == active) main?.leafId else lane.leafId
                val parent = lane.parentName
                    ?.takeIf { it == SessionTreeStore.MAIN_LANE || (it in validNames && it != lane.name) }
                    ?: SessionTreeStore.MAIN_LANE
                result += nodeFor(
                    lane = lane,
                    laneName = lane.name,
                    displayName = laneDisplayName(lane),
                    parentName = parent,
                    leafId = effectiveLeaf,
                    updatedAt = lane.updatedAt,
                )
            }
        return result
    }

    suspend fun resolveLeaf(sessionId: String, laneName: String): String? {
        val lanes = repository.observeLanes(sessionId).first()
        val cursor = repository.sessionBranchCursor(sessionId)
        val main = lanes.firstOrNull { it.name == SessionTreeStore.MAIN_LANE }
        val active = activeLaneName(sessionId)
        return if (laneName == SessionTreeStore.MAIN_LANE) {
            if (active == SessionTreeStore.MAIN_LANE) main?.leafId else cursor.mainParkedLeafId
        } else {
            if (laneName == active) main?.leafId else lanes.firstOrNull { it.name == laneName }?.leafId
        }
    }

    suspend fun createBranch(
        sessionId: String,
        displayName: String,
        atEntryId: String?,
        parentName: String? = null,
    ): HarnessLaneEntity {
        val trimmed = displayName.trim().take(MAX_NAME_LENGTH).ifBlank { "新分支" }
        val laneName = "$BRANCH_PREFIX${UUID.randomUUID().toString().take(8)}"
        check(repository.findLane(sessionId, laneName) == null) { "分支标识冲突，请重试" }
        val lane = repository.ensureLane(sessionId, laneName, atEntryId)
        repository.setLaneDisplayName(sessionId, laneName, trimmed)
        val parent = (parentName ?: activeLaneName(sessionId)).takeIf { it != SessionTreeStore.MAIN_LANE }
            ?: SessionTreeStore.MAIN_LANE
        repository.setLaneParentName(sessionId, laneName, parent)
        return repository.findLane(sessionId, laneName) ?: lane.copy(displayName = trimmed, parentName = parent)
    }

    /** 在 [parentLaneName] 当前末端新建子分支（不自动切换，由调用方决定）。 */
    suspend fun createChildBranch(sessionId: String, parentLaneName: String, displayName: String): HarnessLaneEntity {
        val parent = if (parentLaneName == SessionTreeStore.MAIN_LANE) SessionTreeStore.MAIN_LANE else parentLaneName
        val anchor = resolveLeaf(sessionId, parent)
        return createBranch(sessionId, displayName, anchor, parent)
    }

    /** 切换活动分支：寄存旧游标、恢复目标游标，并把 main 实时游标移到目标叶。 */
    suspend fun switchBranch(sessionId: String, targetLaneName: String): Boolean {
        val lanes = repository.observeLanes(sessionId).first()
        val main = repository.findLane(sessionId, SessionTreeStore.MAIN_LANE)
            ?: repository.ensureLane(sessionId, SessionTreeStore.MAIN_LANE)
        if (main.currentOperationId != null) return false
        if (targetLaneName != SessionTreeStore.MAIN_LANE) {
            val target = lanes.firstOrNull { it.name == targetLaneName && it.name.startsWith(BRANCH_PREFIX) }
                ?: return false
            if (target.currentOperationId != null) return false
        }
        val cursor = repository.sessionBranchCursor(sessionId)
        val validNames = lanes.mapTo(mutableSetOf()) { it.name }
        val currentActive = cursor.activeLaneName.takeIf {
            it == SessionTreeStore.MAIN_LANE || (it in validNames && it.startsWith(BRANCH_PREFIX))
        } ?: SessionTreeStore.MAIN_LANE
        if (currentActive == targetLaneName) return true

        var parkedMain = cursor.mainParkedLeafId
        if (currentActive == SessionTreeStore.MAIN_LANE) {
            parkedMain = main.leafId
        } else {
            repository.moveLane(sessionId, currentActive, main.leafId)
        }
        val targetLeaf = if (targetLaneName == SessionTreeStore.MAIN_LANE) {
            parkedMain
        } else {
            repository.findLane(sessionId, targetLaneName)?.leafId
        }
        repository.setSessionBranchCursor(sessionId, targetLaneName, parkedMain)
        treeStore.moveTo(sessionId, targetLeaf)
        return true
    }

    suspend fun renameBranch(sessionId: String, laneName: String, displayName: String): Boolean {
        if (!laneName.startsWith(BRANCH_PREFIX)) return false
        val trimmed = displayName.trim().take(MAX_NAME_LENGTH)
        if (trimmed.isBlank()) return false
        if (repository.findLane(sessionId, laneName) == null) return false
        repository.setLaneDisplayName(sessionId, laneName, trimmed)
        return true
    }

    suspend fun deleteBranch(sessionId: String, laneName: String): Boolean {
        if (!laneName.startsWith(BRANCH_PREFIX)) return false
        val lanes = repository.observeLanes(sessionId).first()
        val lane = lanes.firstOrNull { it.name == laneName } ?: return false
        if (activeLaneName(sessionId) == laneName || lane.currentOperationId != null) return false
        val parent = lane.parentName?.takeIf {
            it == SessionTreeStore.MAIN_LANE || (lanes.any { l -> l.name == it } && it != laneName)
        } ?: SessionTreeStore.MAIN_LANE
        lanes.filter { it.parentName == laneName }.forEach { child ->
            repository.setLaneParentName(sessionId, child.name, parent)
        }
        return repository.deleteLane(sessionId, laneName)
    }

    companion object {
        const val BRANCH_PREFIX = "branch:"
        private const val MAX_NAME_LENGTH = 48
        const val DEFAULT_BRANCH_NAME = "新分支"

        /** 旧数据 displayName 为空时从 lane 名解析；新分支一定写入 displayName。 */
        fun laneDisplayName(lane: HarnessLaneEntity): String {
            lane.displayName.trim().takeIf { it.isNotEmpty() }?.let { return it }
            if (!lane.name.startsWith(BRANCH_PREFIX)) return "主线"
            val legacy = lane.name.removePrefix(BRANCH_PREFIX)
            val slug = if (legacy.contains(':')) legacy.substringAfter(':') else ""
            return slug.replace('-', ' ').trim().takeIf { it.isNotEmpty() } ?: DEFAULT_BRANCH_NAME
        }
    }
}
