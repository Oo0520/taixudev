package top.wkbin.taixu.harness.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import top.wkbin.taixu.core.database.HarnessLaneEntity
import top.wkbin.taixu.core.database.HarnessRuntimeRepository
import top.wkbin.taixu.core.database.HarnessSessionRepository
import top.wkbin.taixu.harness.checkpoint.SessionForkConversationRewinder

/**
 * 把旧版本的单会话 lane 分支（`branch:*`）迁移为独立分支会话：
 * - 每个 branch lane 以当前叶子的路径克隆一条新会话，写入 parentSessionId/branchSourceLane；
 * - 父分支先迁移，子分支挂到迁移后的父会话 id；
 * - 迁移完成后恢复源会话 main 游标并删除旧 branch lanes。
 * 通过 `branchSourceLane` 保证重复调用幂等。
 */
class ConversationBranchMigration(
    private val sessionDao: HarnessSessionRepository,
    private val repository: HarnessRuntimeRepository,
    private val treeStore: SessionTreeStore,
    private val forker: SessionForkConversationRewinder,
    private val transactionRunner: top.wkbin.taixu.core.database.HarnessTransactionRunner? = null,
) {
    suspend fun migrateAll(): Int {
        val snapshot = sessionDao.listAll()
        var migrated = 0
        for (session in snapshot) {
            migrated += try {
                migrateSession(session.id)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                0
            }
        }
        return migrated
    }

    suspend fun migrateSession(sessionId: String): Int {
        val session = sessionDao.findById(sessionId) ?: return 0
        val lanes = repository.observeLanes(sessionId).first()
        val branches = lanes.filter { it.name.startsWith(ConversationBranchTreeService.BRANCH_PREFIX) }
        if (branches.isEmpty()) {
            if (session.activeLaneName != SessionTreeStore.MAIN_LANE || session.mainParkedLeafId != null) {
                sessionDao.upsert(session.copy(activeLaneName = SessionTreeStore.MAIN_LANE, mainParkedLeafId = null))
            }
            return 0
        }
        val main = lanes.firstOrNull { it.name == SessionTreeStore.MAIN_LANE }
        val byName = branches.associateBy { it.name }
        val allSessions = sessionDao.listAll()
        val byId = allSessions.associateBy { it.id }
        fun descendsFromSource(candidate: top.wkbin.taixu.core.database.HarnessSessionEntity): Boolean {
            var cursor = candidate.parentSessionId
            val seen = HashSet<String>()
            var guard = 0
            while (cursor != null && guard++ <= allSessions.size && seen.add(cursor)) {
                if (cursor == sessionId) return true
                cursor = byId[cursor]?.parentSessionId
            }
            return false
        }
        val existing = allSessions
            .filter { it.branchSourceLane != null && descendsFromSource(it) }
            .associateBy { it.branchSourceLane!! }
        val mapped = HashMap<String, String>()
        val depths = HashMap<String, Int>()
        fun depth(lane: HarnessLaneEntity, visiting: MutableSet<String> = HashSet()): Int {
            depths[lane.name]?.let { return it }
            if (!visiting.add(lane.name)) return 0
            val parent = lane.parentName?.let { byName[it] }
            val d = if (parent != null) depth(parent, visiting) + 1 else 0
            depths[lane.name] = d
            return d
        }
        var created = 0
        branches.sortedWith(compareBy({ depth(it) }, { it.name })).forEach { lane ->
            val existingId = existing[lane.name]?.id
            if (existingId != null) {
                mapped[lane.name] = existingId
                return@forEach
            }
            val effectiveLeaf = if (session.activeLaneName == lane.name) main?.leafId else lane.leafId
            val parentId = lane.parentName?.let { parentName ->
                if (parentName == SessionTreeStore.MAIN_LANE) sessionId
                else mapped[parentName] ?: existing[parentName]?.id ?: sessionId
            } ?: sessionId
            val newId = forker.forkBranchSession(
                sourceSessionId = sessionId,
                atEntryId = effectiveLeaf,
                titleOverride = ConversationBranchTreeService.laneDisplayName(lane),
                parentSessionId = parentId,
                originEntryId = effectiveLeaf,
                sourceLane = lane.name,
                allowEmpty = true,
            )
            if (newId != null) {
                mapped[lane.name] = newId
                created++
            }
        }
        val finish: suspend () -> Unit = {
            if (session.activeLaneName != SessionTreeStore.MAIN_LANE) {
                treeStore.moveTo(sessionId, session.mainParkedLeafId, SessionTreeStore.MAIN_LANE)
                sessionDao.upsert(session.copy(activeLaneName = SessionTreeStore.MAIN_LANE, mainParkedLeafId = null))
            } else if (session.mainParkedLeafId != null) {
                sessionDao.upsert(session.copy(mainParkedLeafId = null))
            }
            branches.forEach { lane -> repository.deleteLane(sessionId, lane.name) }
        }
        if (transactionRunner != null) transactionRunner.run { finish() } else finish()
        return created
    }
}
