package top.wkbin.taixu.ui.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import top.wkbin.taixu.feature.chat.R
import top.wkbin.taixu.ui.components.RuntimeIcon
import top.wkbin.taixu.ui.components.RuntimeIconName
import top.wkbin.taixu.ui.miuix.RuntimeTheme
import top.yukonga.miuix.kmp.basic.Text

/** 单条助手消息的语音播报控制器（点击即朗读该消息，再点停止；同一时刻只播一条）。 */
internal class MessageSpeechController(private val appContext: Context) {
    var speakingMessageId by mutableStateOf<String?>(null)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var initializing = false
    private var pending: Pair<String, String>? = null

    fun toggle(messageId: String, text: String) {
        if (speakingMessageId == messageId) {
            stop()
            return
        }
        val body = text.trim()
        if (body.isEmpty()) return
        stop()
        speakingMessageId = messageId
        pending = messageId to body
        if (initializing) return
        val existing = engine
        if (existing != null) {
            pending = null
            existing.speak(body, TextToSpeech.QUEUE_FLUSH, null, messageId)
            return
        }
        initializing = true
        engine = TextToSpeech(appContext) { status ->
            initializing = false
            val tts = engine
            if (status != TextToSpeech.SUCCESS || tts == null) {
                engine = null
                pending = null
                speakingMessageId = null
                Toast.makeText(appContext, R.string.chat_speech_unavailable, Toast.LENGTH_SHORT).show()
                return@TextToSpeech
            }
            tts.language = Locale.getDefault()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finish(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)

                @Deprecated("Required by platform")
                override fun onError(utteranceId: String?) = finish(utteranceId)

                private fun finish(utteranceId: String?) {
                    mainHandler.post { if (speakingMessageId == utteranceId) speakingMessageId = null }
                }
            })
            val request = pending
            pending = null
            if (request != null && speakingMessageId == request.first) {
                tts.speak(request.second, TextToSpeech.QUEUE_FLUSH, null, request.first)
            }
        }
    }

    fun stop() {
        pending = null
        speakingMessageId = null
        runCatching { engine?.stop() }
    }

    fun dispose() {
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        initializing = false
        mainHandler.removeCallbacksAndMessages(null)
    }
}

internal val LocalMessageSpeech = staticCompositionLocalOf<MessageSpeechController?> { null }

@Composable
internal fun rememberMessageSpeechController(): MessageSpeechController {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { MessageSpeechController(context) }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    return controller
}

@Composable
internal fun MessageSpeechButton(
    speaking: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (speaking) RuntimeTheme.colorScheme.primary else RuntimeTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RuntimeIcon(
            if (speaking) RuntimeIconName.VolumeOff else RuntimeIconName.VolumeOn,
            Modifier.size(16.dp),
            tint,
        )
        Text(
            text = stringResource(
                if (speaking) R.string.chat_message_speech_stop else R.string.chat_message_speech_play,
            ),
            fontSize = 12.sp,
            color = tint,
        )
    }
}
