package top.wkbin.taixu.harness.session

import kotlinx.coroutines.flow.first
import top.wkbin.taixu.core.database.HarnessEntryHeader
import top.wkbin.taixu.core.database.HarnessRuntimeRepository
import top.wkbin.taixu.harness.AssistantText
import top.wkbin.taixu.harness.HarnessMessage
import top.wkbin.taixu.harness.ToolCall
import top.wkbin.taixu.harness.UserMessage

/** 消息级多候选切换信息（同一回答槽的兄弟根；不是分支，不进分支树）。 */
data class MessageVariantSwitcher(
    val slotId: String,
    val activeRootId: String,
    /** 1-based 当前候选序号。 */
    val index: Int,
    val count: Int,
    val prevRootId: String?,
    val nextRootId: String?,
)

/** 纯结构投影：只处理当前主 lane 的消息候选，排除其他 lane / 子智能体专属子树。 */
internal object MessageVariantProjection {
    private val ANSWER_ROOT_TYPES = setOf("assistant", "tool_call")

    fun switchers(
        headers: List<HarnessEntryHeader>,
        messages: List<HarnessMessage>,
        excludedEntryIds: Set<String> = emptySet(),
    ): Map<String, MessageVariantSwitcher> {
        if (headers.isEmpty() || messages.isEmpty()) return emptyMap()
        val byId = headers.associateBy { it.id }
        val children = HashMap<String?, MutableList<HarnessEntryHeader>>()
        headers.forEach { h ->
            if (h.id !in excludedEntryIds) children.getOrPut(h.parentId) { ArrayList() } += h
        }
        children.values.forEach { list -> list.sortBy { it.sequence } }
        val result = HashMap<String, MessageVariantSwitcher>()

        // 用户消息候选：同一父节点下多个 user 消息（排除其他 lane / 子智能体）。
        messages.filterIsInstance<UserMessage>().forEach { message ->
            if (message.id in excludedEntryIds) return@forEach
            val header = byId[message.id] ?: return@forEach
            val siblings = children[header.parentId].orEmpty().filter {
                it.id !in excludedEntryIds && it.entryType == "message" && it.customType == "user"
            }
            if (siblings.size < 2) return@forEach
            val index = siblings.indexOfFirst { it.id == header.id }
            if (index < 0) return@forEach
            result[message.id] = MessageVariantSwitcher(
                slotId = header.parentId ?: "root",
                activeRootId = header.id,
                index = index + 1,
                count = siblings.size,
                prevRootId = siblings.getOrNull(index - 1)?.id,
                nextRootId = siblings.getOrNull(index + 1)?.id,
            )
        }

        // 回答候选：每个用户锚点下，沿非 message 控制节点穿透找到所有 assistant/tool_call 尝试根。
        val assistantTurns = ArrayList<Pair<String, String>>() // anchor user id -> last visible assistant/tool_call id
        var anchorId: String? = null
        var lastOutputId: String? = null
        fun flushTurn() {
            val a = anchorId
            val o = lastOutputId
            if (a != null && o != null) assistantTurns += a to o
        }
        messages.forEach { message ->
            if (message.id in excludedEntryIds) return@forEach
            when (message) {
                is UserMessage -> {
                    flushTurn()
                    anchorId = message.id
                    lastOutputId = null
                }
                is AssistantText -> if (anchorId != null) lastOutputId = message.id
                is ToolCall -> if (anchorId != null) lastOutputId = message.id
                else -> Unit
            }
        }
        flushTurn()

        assistantTurns.forEach { (anchor, lastOutput) ->
            val anchorHeader = byId[anchor] ?: return@forEach
            val roots = messageRootsUnder(anchorHeader, children, excludedEntryIds)
                .filter { it.id !in excludedEntryIds && it.customType in ANSWER_ROOT_TYPES }
                .distinctBy { it.id }
            if (roots.size < 2) return@forEach
            val rootIds = roots.mapTo(HashSet()) { it.id }
            var cursor = byId[lastOutput]?.parentId
            var activeRootId: String? = lastOutput.takeIf { it in rootIds }
            var guard = 0
            while (activeRootId == null && cursor != null && guard++ <= headers.size) {
                if (cursor == anchor) break
                if (cursor in rootIds) {
                    activeRootId = cursor
                    break
                }
                cursor = byId[cursor]?.parentId
            }
            val resolved = activeRootId ?: return@forEach
            val index = roots.indexOfFirst { it.id == resolved }
            if (index < 0) return@forEach
            result[lastOutput] = MessageVariantSwitcher(
                slotId = anchor,
                activeRootId = resolved,
                index = index + 1,
                count = roots.size,
                prevRootId = roots.getOrNull(index - 1)?.id,
                nextRootId = roots.getOrNull(index + 1)?.id,
            )
        }
        return result
    }

    private fun messageRootsUnder(
        anchor: HarnessEntryHeader,
        children: Map<String?, List<HarnessEntryHeader>>,
        excludedEntryIds: Set<String>,
    ): List<HarnessEntryHeader> {
        val out = ArrayList<HarnessEntryHeader>()
        val stack = ArrayDeque<HarnessEntryHeader>()
        val visited = HashSet<String>()
        children[anchor.id].orEmpty().forEach { if (it.id !in excludedEntryIds) stack.addLast(it) }
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (!visited.add(node.id) || node.id in excludedEntryIds) continue
            if (node.entryType == "message") {
                out += node
            } else {
                children[node.id].orEmpty().forEach { if (it.id !in excludedEntryIds) stack.addLast(it) }
            }
        }
        return out.sortedBy { it.sequence }
    }

    /** 目标候选子树中 sequence 最大的非隔离叶子；带环路保护，不进入其他 lane / 子智能体子树。 */
    fun latestLeaf(
        rootId: String,
        headers: List<HarnessEntryHeader>,
        excludedEntryIds: Set<String> = emptySet(),
    ): String? {
        if (rootId in excludedEntryIds) return null
        val byId = headers.associateBy { it.id }
        if (rootId !in byId) return null
        val children = HashMap<String?, MutableList<HarnessEntryHeader>>()
        headers.forEach { h ->
            if (h.id !in excludedEntryIds) children.getOrPut(h.parentId) { ArrayList() } += h
        }
        val visited = HashSet<String>()
        val stack = ArrayDeque<String>()
        stack.addLast(rootId)
        var bestId: String? = null
        var bestSequence = Long.MIN_VALUE
        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!visited.add(id) || id in excludedEntryIds) continue
            val kids = children[id].orEmpty().filter { it.id !in visited && it.id !in excludedEntryIds }
            if (kids.isEmpty()) {
                val sequence = byId[id]?.sequence ?: Long.MIN_VALUE
                if (sequence > bestSequence) {
                    bestSequence = sequence
                    bestId = id
                }
            } else {
                kids.forEach { stack.addLast(it.id) }
            }
        }
        return bestId
    }
}

/** 消息变体读取与切换（重新生成回答 / 编辑用户消息）。 */
class MessageVariantService(
    private val repository: HarnessRuntimeRepository,
    private val treeStore: SessionTreeStore,
) {
    suspend fun switchers(sessionId: String, messages: List<HarnessMessage>): Map<String, MessageVariantSwitcher> {
        if (sessionId.isBlank() || messages.isEmpty()) return emptyMap()
        val headers = repository.listEntryHeaders(sessionId)
        val excluded = foreignLaneEntryIds(sessionId, headers)
        return MessageVariantProjection.switchers(headers, messages, excluded)
    }

    /** 解析候选目标叶子；排除其他 lane / 子智能体专属节点，防止切到不属于当前主线的历史。 */
    suspend fun targetLeaf(sessionId: String, rootId: String): String? {
        if (sessionId.isBlank() || rootId.isBlank()) return null
        val headers = repository.listEntryHeaders(sessionId)
        val excluded = foreignLaneEntryIds(sessionId, headers)
        return MessageVariantProjection.latestLeaf(rootId, headers, excluded)
    }

    private suspend fun foreignLaneEntryIds(
        sessionId: String,
        headers: List<HarnessEntryHeader>,
    ): Set<String> {
        val lanes = repository.observeLanes(sessionId).first()
        if (lanes.isEmpty()) return emptySet()
        val byId = headers.associateBy { it.id }
        val mainPath = HashSet<String>()
        var cursor = lanes.firstOrNull { it.name == SessionTreeStore.MAIN_LANE }?.leafId
        var guard = 0
        while (cursor != null && guard++ <= headers.size) {
            if (!mainPath.add(cursor)) break
            cursor = byId[cursor]?.parentId
        }
        val excluded = HashSet<String>()
        lanes.filter { it.name != SessionTreeStore.MAIN_LANE }.forEach { lane ->
            var node = lane.leafId
            var steps = 0
            while (node != null && node !in mainPath && steps++ <= headers.size) {
                if (!excluded.add(node)) break
                node = byId[node]?.parentId
            }
        }
        return excluded
    }
}
