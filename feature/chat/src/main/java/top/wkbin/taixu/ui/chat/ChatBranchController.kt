package top.wkbin.taixu.ui.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import top.wkbin.taixu.core.database.HarnessRuntimeRepository
import top.wkbin.taixu.core.database.HarnessSessionEntity
import top.wkbin.taixu.core.database.HarnessSessionRepository
import top.wkbin.taixu.harness.checkpoint.SessionForkConversationRewinder
import top.wkbin.taixu.harness.events.HarnessEvent
import top.wkbin.taixu.harness.session.BranchTreeNode
import top.wkbin.taixu.harness.session.ConversationBranch
import top.wkbin.taixu.harness.session.ConversationBranchKind
import top.wkbin.taixu.harness.session.ConversationBranchTreeService
import top.wkbin.taixu.harness.session.InteractiveSessionControl
import top.wkbin.taixu.harness.session.LaneManager
import top.wkbin.taixu.harness.session.MessageVariantService
import top.wkbin.taixu.harness.session.MessageVariantSwitcher
import top.wkbin.taixu.harness.session.SessionTreeStore

private data class BranchProjectionKey(
    val sessionId: String,
    val messageRevision: Pair<Int, String?>,
    val refresh: Int,
    val eventRevision: Pair<Int, Int>,
)

private data class BranchTreeKey(
    val sessionId: String,
    val title: String,
    val messageRevision: Pair<Int, String?>,
    val refresh: Int,
    val eventRevision: Pair<Int, Int>,
)

/**
 * 会话分支与消息候选控制器（独立文件承载新逻辑，避免 ChatViewModel 存量基线行数上涨）。
 *
 * - [branches]：旧投影，仅继续供子智能体卡片使用（子智能体不进分支图）；
 * - [branchTree]：手动分支树画布数据；
 * - [messageVariants]：消息级候选切换信息（回答重新生成 / 用户消息编辑），不进分支树。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatBranchController(
    private val scope: CoroutineScope,
    private val harnessLoop: InteractiveSessionControl,
    private val sessionDao: HarnessSessionRepository,
    private val runtimeRepository: HarnessRuntimeRepository,
    private val laneManager: LaneManager,
    private val branchTreeService: ConversationBranchTreeService,
    private val variantService: MessageVariantService,
    private val forker: SessionForkConversationRewinder,
    private val sessionStartup: ChatSessionStartup,
    runtimeEvents: StateFlow<List<HarnessEvent>>,
    private val notice: (String) -> Unit,
) {
    private val refresh = MutableStateFlow(0)
    private val _branchDeletedEvents = MutableSharedFlow<top.wkbin.taixu.harness.session.DeletedBranchSnapshot>(extraBufferCapacity = 1)
    val branchDeletedEvents: SharedFlow<top.wkbin.taixu.harness.session.DeletedBranchSnapshot> = _branchDeletedEvents.asSharedFlow()
    private val _pendingDeletedBranch = MutableStateFlow<top.wkbin.taixu.harness.session.DeletedBranchSnapshot?>(null)
    val pendingDeletedBranch: StateFlow<top.wkbin.taixu.harness.session.DeletedBranchSnapshot?> = _pendingDeletedBranch.asStateFlow()
    private var pendingDeletedToken = 0
    private val messageRevision = harnessLoop.messages
        .map { list -> list.size to list.lastOrNull()?.id }
        .distinctUntilChanged()
    private val eventRevision = runtimeEvents
        .map { events -> events.size to (events.lastOrNull()?.hashCode() ?: 0) }
        .distinctUntilChanged()

    /** 旧分支投影：保留给子智能体协同卡片；会话分支 UI 已改用 [branchTree]。 */
    val branches: StateFlow<List<ConversationBranch>> = combine(
        harnessLoop.currentSessionId,
        messageRevision,
        refresh,
        eventRevision,
    ) { sessionId, messageRev, refreshValue, eventRev ->
        BranchProjectionKey(sessionId, messageRev, refreshValue, eventRev)
    }.distinctUntilChanged().mapLatest { key ->
        if (key.sessionId.isBlank()) emptyList()
        else try {
            laneManager.branches(key.sessionId)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            emptyList()
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 手动分支树：根节点 = 主线（显示会话标题），子节点 = 手动分支（显示对话名）。 */
    val branchTree: StateFlow<List<BranchTreeNode>> = combine(
        harnessLoop.currentSessionId,
        sessionDao.observeAll(),
        messageRevision,
        refresh,
        eventRevision,
    ) { sessionId, sessions, messageRev, refreshValue, eventRev ->
        val title = sessions.firstOrNull { it.id == sessionId }?.title.orEmpty()
        BranchTreeKey(sessionId, title, messageRev, refreshValue, eventRev)
    }.distinctUntilChanged().mapLatest { key ->
        if (key.sessionId.isBlank()) emptyList()
        else try {
            branchTreeService.tree(key.sessionId, key.title)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            emptyList()
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 消息级候选切换器：key = 显示候选切换器的消息 id（用户消息或该轮最后一个助手正文）。 */
    private val _messageVariants = MutableStateFlow<Map<String, MessageVariantSwitcher>>(emptyMap())
    val messageVariants: StateFlow<Map<String, MessageVariantSwitcher>> = _messageVariants.asStateFlow()

    init {
        scope.launch {
            combine(
                harnessLoop.currentSessionId,
                messageRevision,
                harnessLoop.running,
                refresh,
            ) { sessionId, messageRev, isRunning, refreshValue ->
                VariantProjectionKey(sessionId, messageRev, isRunning, refreshValue)
            }
                .distinctUntilChanged().mapLatest { key ->
                    val sessionId = key.sessionId
                    if (sessionId.isBlank()) emptyMap()
                    else try {
                        variantService.switchers(sessionId, harnessLoop.messages.value)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { _messageVariants.value = it }
        }
    }

    fun createBranch(messageId: String, displayName: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，结束或停止后再创建分支")
            return
        }
        scope.launch {
            try {
                val parent = branchTreeService.activeLaneName(sessionId)
                val lane = branchTreeService.createBranch(sessionId, displayName, messageId, parent)
                if (!branchTreeService.switchBranch(sessionId, lane.name)) {
                    notice("切换分支失败，请稍后重试")
                } else {
                    harnessLoop.reloadActiveBranch(sessionId)
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("创建分支失败：${e.message ?: "unknown"}")
            }
        }
    }

    fun switchBranch(laneName: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，结束或停止后再切换分支")
            return
        }
        scope.launch {
            try {
                if (!branchTreeService.switchBranch(sessionId, laneName)) {
                    notice("切换分支失败，请稍后重试")
                } else {
                    harnessLoop.reloadActiveBranch(sessionId)
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("切换分支失败：${e.message ?: "unknown"}")
            }
        }
    }

    fun createChildBranch(parentLaneName: String, displayName: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，结束或停止后再创建分支")
            return
        }
        scope.launch {
            try {
                val lane = branchTreeService.createChildBranch(sessionId, parentLaneName, displayName)
                if (!branchTreeService.switchBranch(sessionId, lane.name)) {
                    notice("已创建分支，但切换失败")
                } else {
                    harnessLoop.reloadActiveBranch(sessionId)
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("创建分支失败：${e.message ?: "unknown"}")
            }
        }
    }

    fun renameBranch(laneName: String, displayName: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        scope.launch {
            try {
                if (laneName == top.wkbin.taixu.harness.session.SessionTreeStore.MAIN_LANE) {
                    harnessLoop.renameSession(sessionId, displayName.trim().take(48))
                } else if (!branchTreeService.renameBranch(sessionId, laneName, displayName)) {
                    notice("重命名失败：名称为空或分支不存在")
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("重命名失败：${e.message ?: "unknown"}")
            }
        }
    }

    fun deleteBranch(laneName: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，无法删除分支")
            return
        }
        scope.launch {
            try {
                val snapshot = branchTreeService.deleteBranchSnapshot(sessionId, laneName)
                if (snapshot == null) {
                    notice("无法删除：当前分支或运行中的分支不能删除")
                } else {
                    _pendingDeletedBranch.value = snapshot
                    val token = ++pendingDeletedToken
                    _branchDeletedEvents.tryEmit(snapshot)
                    launch {
                        delay(8_000)
                        if (pendingDeletedToken == token) _pendingDeletedBranch.value = null
                    }
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("删除分支失败：${e.message ?: "unknown"}")
            }
        }
    }

    fun undoDeletedBranch() {
        scope.launch {
            val snapshot = _pendingDeletedBranch.value ?: return@launch
            _pendingDeletedBranch.value = null
            pendingDeletedToken++
            if (branchTreeService.restoreDeletedBranch(snapshot)) {
                notice("已恢复分支")
                refresh.value++
            }
        }
    }

    fun switchMessageVariant(rootId: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，结束或停止后再切换候选")
            return
        }
        scope.launch {
            try {
                if (!variantService.switchVariant(sessionId, rootId)) {
                    notice("切换候选失败，请稍后重试")
                } else {
                    val loaded = harnessLoop.loadActiveBranchMessages(sessionId)
                    if (loaded == null) {
                        notice("切换候选失败，请稍后重试")
                    } else {
                        val fresh = variantService.switchers(sessionId, loaded)
                        harnessLoop.replaceActiveBranchMessages(sessionId, loaded)
                        _messageVariants.value = fresh
                    }
                }
                refresh.value++
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                notice("切换候选失败：${e.message ?: "unknown"}")
            }
        }
    }

    /** 把分支/主线当前上下文复制为新会话（侧栏可见），成功后自动切换过去。 */
    fun forkToNewSession(laneName: String, title: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        sessionStartup.select(scope) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val leaf = branchTreeService.resolveLeaf(sessionId, laneName)
                    val newId = forker.forkAtEntry(sessionId, leaf, title.takeIf { it.isNotBlank() })
                        ?: error("当前分支没有可复制的对话")
                    harnessLoop.loadSession(newId)
                    notice("已创建新会话")
                }.onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    notice("转为新会话失败：${failure.message ?: "unknown"}")
                }
            }
        }
    }
}

private data class VariantProjectionKey(
    val sessionId: String,
    val messageRevision: Pair<Int, String?>,
    val running: Boolean,
    val refresh: Int,
)

/** 分支树当前节点 → 顶栏/工作台展示用的旧分支模型（仅用于展示当前分支名与状态）。 */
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
