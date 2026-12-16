package top.wkbin.taixu.harness.session

import top.wkbin.taixu.core.database.HarnessEntryHeader
import top.wkbin.taixu.core.database.HarnessRuntimeRepository
import top.wkbin.taixu.harness.AssistantText
import top.wkbin.taixu.harness.HarnessMessage
import top.wkbin.taixu.harness.UserMessage

/** 消息级多候选切换信息（不是分支，不进分支树）。 */
data class MessageVariantSwitcher(
    val slotId: String,
    val activeRootId: String,
    /** 1-based 当前候选序号。 */
    val index: Int,
    val count: Int,
    val prevRootId: String?,
    val nextRootId: String?,
)

/** 纯结构投影：同一父节点下的同类消息候选（重新生成回答 / 编辑用户消息）。 */
internal object MessageVariantProjection {
    private val ANSWER_ROOT_TYPES = setOf("assistant", "tool_call")

    fun switchers(
        headers: List<HarnessEntryHeader>,
        messages: List<HarnessMessage>,
    ): Map<String, MessageVariantSwitcher> {
        if (headers.isEmpty() || messages.isEmpty()) return emptyMap()
        val byId = headers.associateBy { it.id }
        val children = headers.groupBy { it.parentId }
        val result = HashMap<String, MessageVariantSwitcher>()

        fun childrenOf(parentId: String?): List<HarnessEntryHeader> =
            children[parentId].orEmpty().sortedBy { it.sequence }

        fun messageRootsUnder(parentId: String?): List<HarnessEntryHeader> {
            val out = ArrayList<HarnessEntryHeader>()
            fun visit(node: HarnessEntryHeader) {
                if (node.entryType == "message") {
                    out += node
                } else {
                    childrenOf(node.id).forEach(::visit)
                }
            }
            childrenOf(parentId).forEach(::visit)
            return out
        }

        // 用户消息候选：同一父节点下多个 user 消息。
        messages.filterIsInstance<UserMessage>().forEach { message ->
            val header = byId[message.id] ?: return@forEach
            val siblings = childrenOf(header.parentId).filter {
                it.entryType == "message" && it.customType == "user"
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

        // 回答候选：同一用户消息锚点下的多个 assistant/tool_call 尝试根。
        val assistantTurns = mutableListOf<Pair<String, String>>() // anchor user id -> last AssistantText id
        var anchor: UserMessage? = null
        var lastAssistant: AssistantText? = null
        fun flushTurn() {
            val currentAnchor = anchor
            val currentLast = lastAssistant
            if (currentAnchor != null && currentLast != null) {
                assistantTurns += currentAnchor.id to currentLast.id
            }
        }
        messages.forEach { message ->
            when (message) {
                is UserMessage -> {
                    flushTurn()
                    anchor = message
                    lastAssistant = null
                }
                is AssistantText -> if (anchor != null) lastAssistant = message
                else -> Unit
            }
        }
        flushTurn()

        assistantTurns.forEach { (anchorId, lastAssistantId) ->
            val roots = messageRootsUnder(anchorId)
                .filter { it.customType in ANSWER_ROOT_TYPES }
                .distinctBy { it.id }
            if (roots.size < 2) return@forEach
            val rootIds = roots.mapTo(mutableSetOf()) { it.id }
            var cursor = byId[lastAssistantId]?.parentId
            var activeRootId: String? = lastAssistantId.takeIf { it in rootIds }
            while (activeRootId == null && cursor != null) {
                if (cursor in rootIds) {
                    activeRootId = cursor
                    break
                }
                cursor = byId[cursor]?.parentId
                if (cursor == anchorId) break
            }
            val resolved = activeRootId ?: return@forEach
            val index = roots.indexOfFirst { it.id == resolved }
            if (index < 0) return@forEach
            result[lastAssistantId] = MessageVariantSwitcher(
                slotId = anchorId,
                activeRootId = resolved,
                index = index + 1,
                count = roots.size,
                prevRootId = roots.getOrNull(index - 1)?.id,
                nextRootId = roots.getOrNull(index + 1)?.id,
            )
        }
        return result
    }

    /** 目标候选子树中 sequence 最大的叶子，用于切换游标。 */
    fun latestLeaf(rootId: String, headers: List<HarnessEntryHeader>): String? {
        val children = headers.groupBy { it.parentId }
        if (headers.none { it.id == rootId }) return null
        var bestId: String? = null
        var bestSequence = Long.MIN_VALUE
        val visited = HashSet<String>()
        fun visit(id: String) {
            if (!visited.add(id)) return
            val kids = children[id].orEmpty()
            if (kids.isEmpty()) {
                val sequence = headers.firstOrNull { it.id == id }?.sequence ?: return
                if (sequence > bestSequence) {
                    bestSequence = sequence
                    bestId = id
                }
                return
            }
            kids.forEach { visit(it.id) }
        }
        visit(rootId)
        return bestId ?: rootId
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
        return MessageVariantProjection.switchers(headers, messages)
    }

    suspend fun switchVariant(sessionId: String, rootId: String): Boolean {
        val main = repository.findLane(sessionId, SessionTreeStore.MAIN_LANE)
        if (main?.currentOperationId != null) return false
        val headers = repository.listEntryHeaders(sessionId)
        val targetLeaf = MessageVariantProjection.latestLeaf(rootId, headers) ?: return false
        treeStore.moveTo(sessionId, targetLeaf)
        return true
    }
}
