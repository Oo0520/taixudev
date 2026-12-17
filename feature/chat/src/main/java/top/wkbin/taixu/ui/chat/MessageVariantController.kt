package top.wkbin.taixu.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.wkbin.taixu.harness.session.InteractiveSessionControl
import top.wkbin.taixu.harness.session.MessageVariantService
import top.wkbin.taixu.harness.session.MessageVariantSwitcher

/** 消息级多候选切换：只投影当前会话主线候选，切换串行化并校验会话未漂移。 */
internal class MessageVariantController(
    private val scope: CoroutineScope,
    private val harnessLoop: InteractiveSessionControl,
    private val service: MessageVariantService,
    private val notice: (String) -> Unit,
) {
    private val _messageVariants = MutableStateFlow<Map<String, MessageVariantSwitcher>>(emptyMap())
    val messageVariants: StateFlow<Map<String, MessageVariantSwitcher>> = _messageVariants.asStateFlow()
    private val switchMutex = Mutex()

    init {
        scope.launch {
            combine(
                harnessLoop.currentSessionId,
                harnessLoop.messages,
                harnessLoop.running,
            ) { sessionId, messages, running -> Triple(sessionId, messages, running) }
                .distinctUntilChanged()
                .mapLatest { (sessionId, messages, _) ->
                    if (sessionId.isBlank() || messages.isEmpty()) emptyMap()
                    else try {
                        service.switchers(sessionId, messages)
                    } catch (c: kotlinx.coroutines.CancellationException) {
                        throw c
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { _messageVariants.value = it }
        }
    }

    fun switchVariant(rootId: String) {
        val sessionId = harnessLoop.currentSessionId.value
        if (sessionId.isBlank()) return
        if (harnessLoop.running.value) {
            notice("正在运行，结束或停止后再切换候选")
            return
        }
        scope.launch {
            switchMutex.withLock {
                if (harnessLoop.currentSessionId.value != sessionId) return@withLock
                val target = try {
                    service.targetLeaf(sessionId, rootId)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (_: Exception) {
                    null
                }
                if (target == null) {
                    notice("切换候选失败，请稍后重试")
                    return@withLock
                }
                if (!harnessLoop.activateMessageVariant(target, sessionId)) {
                    notice(if (harnessLoop.running.value) "正在运行，结束或停止后再切换候选" else "切换候选失败，请稍后重试")
                    return@withLock
                }
                _messageVariants.value = try {
                    service.switchers(sessionId, harnessLoop.messages.value)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (_: Exception) {
                    emptyMap()
                }
            }
        }
    }
}
