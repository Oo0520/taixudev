package top.wkbin.taixu.harness.session

import kotlinx.coroutines.flow.StateFlow
import top.wkbin.taixu.harness.HarnessMessage
import top.wkbin.taixu.harness.PendingMessage
import top.wkbin.taixu.harness.QueuedPrompt
import top.wkbin.taixu.harness.ToolCallStreamProgress
import top.wkbin.taixu.harness.checkpoint.CheckpointMeta
import top.wkbin.taixu.harness.checkpoint.RewindPlan
import top.wkbin.taixu.harness.checkpoint.RewindResult
import top.wkbin.taixu.harness.checkpoint.RewindScope
import top.wkbin.taixu.harness.mcp.McpWorkspaceRecommender
import top.wkbin.taixu.harness.queue.PromptQueue

/** Foreground navigation/editing conveniences layered over the same session runtime. */
interface InteractiveSessionControl : SessionControl, QueuedPromptEditingControl {
    val messages: StateFlow<List<HarnessMessage>>
    val running: StateFlow<Boolean>
    val workspace: StateFlow<String>
    val projectType: StateFlow<String>
    val mcpRecommendations: StateFlow<List<McpWorkspaceRecommender.Recommendation>>
    val error: StateFlow<String?>
    val status: StateFlow<String?>
    /** 前台会话正在流式生成的工具参数预览；正式 ToolCall 发布后清空。 */
    val toolProgress: StateFlow<ToolCallStreamProgress?>
    val thinkingLive: StateFlow<Boolean>
    val pendingMessages: StateFlow<List<PendingMessage>>
    val queuedPrompts: StateFlow<List<QueuedPrompt>>
    fun enableRecommendedMcp(presetId: String)
    fun dismissMcpRecommendation(presetId: String)
    fun sessionCheckpoints(sessionId: String): List<CheckpointMeta>
    fun prepareRewind(sessionId: String, turn: Int, scope: RewindScope): RewindPlan
    suspend fun commitRewind(plan: RewindPlan, workspace: String = ""): RewindResult
    suspend fun undoRewind(sessionId: String, workspace: String = ""): RewindResult?
    suspend fun newSession(title: String, workspace: String = "", projectType: String = "", distribution: String? = null): String
    suspend fun loadSession(id: String)
    suspend fun renameSession(id: String, title: String)
    fun regenerateLast(targetSessionId: String? = null)
    fun retryToolCall(toolCallId: String, targetSessionId: String? = null)
    suspend fun activateBranch(leafId: String?, targetSessionId: String? = null): Boolean
    /** 重载当前活动分支消息流（会话内分支/消息候选切换后刷新，不触发摘要 LLM）。 */
    suspend fun reloadActiveBranch(targetSessionId: String? = null): Boolean = false
    /** 仅读取活动分支历史消息，不替换前台消息流（供候选切换原子更新投影）。 */
    suspend fun loadActiveBranchMessages(targetSessionId: String? = null): List<HarnessMessage>? = null
    /** 将已计算好的活动分支消息写回前台消息流（不重新读库）。 */
    suspend fun replaceActiveBranchMessages(targetSessionId: String?, messages: List<HarnessMessage>): Boolean = false
    fun truncateAndResend(userMessageId: String, newText: String, targetSessionId: String? = null)
    suspend fun deleteMessage(messageId: String, targetSessionId: String? = null)
    fun removePendingMessage(index: Int, targetSessionId: String? = null)
    fun removeQueuedPrompt(queue: PromptQueue, index: Int, targetSessionId: String? = null)
    fun clearPendingMessages(targetSessionId: String? = null)
    fun clearError(targetSessionId: String? = null)
}
