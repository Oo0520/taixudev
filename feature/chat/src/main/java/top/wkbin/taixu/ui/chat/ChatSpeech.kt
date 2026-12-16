package top.wkbin.taixu.ui.chat

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import top.wkbin.taixu.core.datastore.AgentPreferences
import top.wkbin.taixu.feature.chat.R
import top.wkbin.taixu.harness.HarnessMessage
import java.util.Locale

internal data class ChatSpeechToggle(
    val enabled: Boolean,
    val onToggle: () -> Unit,
    val messageSpeech: MessageSpeechController? = null,
)

internal val LocalMessageSpeech = staticCompositionLocalOf<MessageSpeechController?> { null }

/** 单条助手消息的语音播报控制器，复用 ChatSpeech 的同一个 TTS 引擎。 */
internal class MessageSpeechController(private val engine: SystemChatSpeech) {
    var speakingMessageId by mutableStateOf<String?>(null)
        private set
    private var pending: Pair<String, String>? = null

    fun toggle(messageId: String, text: String) {
        if (speakingMessageId == messageId) {
            stop()
            return
        }
        val body = text.trim()
        if (body.isEmpty()) return
        engine.stop()
        speakingMessageId = messageId
        if (!engine.speakManual(body, messageId)) pending = messageId to body
    }

    fun onEngineReady() {
        val request = pending ?: return
        pending = null
        if (speakingMessageId == request.first && !engine.speakManual(request.second, request.first)) {
            clear()
        }
    }

    fun onUtteranceEvent(utteranceId: String?, active: Boolean) {
        if (active) return
        val current = speakingMessageId ?: return
        if (utteranceId == current || utteranceId?.startsWith("manual-$current-") == true) clear()
    }

    fun clear() {
        pending = null
        speakingMessageId = null
    }

    fun stop() {
        pending = null
        speakingMessageId = null
        engine.stop()
    }
}

/** Speech belongs to the visible chat; leaving it releases the engine and queued audio. */
@Composable
internal fun rememberChatSpeech(
    sessionId: String,
    messages: List<HarnessMessage>,
    running: Boolean,
    initializing: Boolean,
): ChatSpeechToggle? {
    if (LocalInspectionMode.current) return null
    val preferences = koinInject<AgentPreferences>()
    val enabled by preferences.autoReadReplies.collectAsStateWithLifecycle(false)
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    val gate = remember { ChatSpeechGate() }
    val messageRef = remember { arrayOfNulls<MessageSpeechController>(1) }
    val fail = rememberUpdatedState {
        messageRef[0]?.clear()
        Toast.makeText(context, R.string.chat_speech_unavailable, Toast.LENGTH_LONG).show()
        scope.launch { preferences.setAutoReadReplies(false) }
    }
    val engine = remember(context) {
        SystemChatSpeech(
            context = context,
            onSpeakingChanged = { speaking = it },
            onUtteranceEvent = { id, active -> messageRef[0]?.onUtteranceEvent(id, active) },
            onFailure = { fail.value() },
        )
    }
    val messageSpeech = remember(engine) { MessageSpeechController(engine) }.also { messageRef[0] = it }
    ChatVoiceBargeInEffect(ttsSpeaking = (enabled || messageSpeech.speakingMessageId != null) && speaking, onBargeIn = engine::stop)
    DisposableEffect(engine) {
        engine.start { ready = true }
        onDispose { engine.close() }
    }
    LaunchedEffect(ready) { if (ready) messageSpeech.onEngineReady() }
    LaunchedEffect(sessionId) {
        engine.stop()
        messageSpeech.clear()
        gate.update(sessionId, emptyList(), false, false)
    }
    LaunchedEffect(sessionId, enabled, initializing, running, messages, ready) {
        gate.update(sessionId, messages, running, enabled && !initializing)
        if (ready && enabled) gate.drain().forEach(engine::speak)
    }
    return ChatSpeechToggle(
        enabled = enabled,
        onToggle = {
            if (enabled) engine.stop()
            scope.launch { preferences.setAutoReadReplies(!enabled) }
        },
        messageSpeech = messageSpeech,
    )
}

internal class SystemChatSpeech(
    private val context: android.content.Context,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onUtteranceEvent: (String?, Boolean) -> Unit = { _, _ -> },
    private val onFailure: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var generation = 0
    private var failed = false
    private var ready = false
    private var prefix = "chat-$generation"

    fun start(onReady: () -> Unit) {
        close()
        val current = ++generation
        failed = false
        prefix = "chat-$current"
        try {
            tts = TextToSpeech(context) { status ->
                handler.post {
                    if (current != generation) return@post
                    val engine = tts ?: return@post
                    if (status != TextToSpeech.SUCCESS) {
                        fail()
                    } else {
                        val language = engine.setLanguage(Locale.getDefault())
                        if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                            fail()
                        } else {
                            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    handler.post {
                                        if (current == generation) {
                                            onSpeakingChanged(true)
                                            onUtteranceEvent(utteranceId, true)
                                        }
                                    }
                                }
                                override fun onDone(utteranceId: String?) {
                                    handler.post {
                                        if (current == generation) {
                                            onSpeakingChanged(false)
                                            onUtteranceEvent(utteranceId, false)
                                        }
                                    }
                                }
                                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                    handler.post {
                                        if (current == generation) {
                                            onSpeakingChanged(false)
                                            onUtteranceEvent(utteranceId, false)
                                        }
                                    }
                                }
                                @Deprecated("Required by platform")
                                override fun onError(utteranceId: String?) {
                                    handler.post {
                                        if (current == generation) {
                                            onSpeakingChanged(false)
                                            onUtteranceEvent(utteranceId, false)
                                            fail()
                                        }
                                    }
                                }
                            })
                            ready = true
                            onReady()
                        }
                    }
                }
            }
        } catch (_: RuntimeException) {
            fail()
        }
    }

    fun speak(text: String) {
        val engine = tts ?: return
        if (!ready) return
        text.chunked(TextToSpeech.getMaxSpeechInputLength()).forEachIndexed { index, chunk ->
            if (engine.speak(chunk, TextToSpeech.QUEUE_ADD, null, "chat-$generation-$index") == TextToSpeech.ERROR) {
                fail()
                return
            }
        }
    }

    fun speakManual(text: String, key: String): Boolean {
        val engine = tts ?: return false
        if (!ready) return false
        val chunks = text.chunked(TextToSpeech.getMaxSpeechInputLength())
        if (chunks.isEmpty()) return false
        chunks.forEachIndexed { index, chunk ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (engine.speak(chunk, mode, null, "manual-$key-$index") == TextToSpeech.ERROR) {
                fail()
                return false
            }
        }
        return true
    }

    fun stop() {
        onUtteranceEvent(null, false)
        onSpeakingChanged(false)
        tts?.stop()
    }

    fun close() {
        generation++
        ready = false
        onSpeakingChanged(false)
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun fail() {
        if (failed) return
        failed = true
        close()
        onFailure()
    }
}
