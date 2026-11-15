package app.wattit.car.car

import android.content.Context
import ai.pleos.playground.stt.SpeechToText
import ai.pleos.playground.stt.constant.ErrorType
import ai.pleos.playground.stt.constant.Mode
import ai.pleos.playground.stt.listener.OnInitializeListener
import ai.pleos.playground.stt.listener.ResultListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** What one listening turn heard. */
sealed interface Heard {
    data class Text(val value: String) : Heard

    /** Nothing was said before the end of speech or the limit. */
    data object Silence : Heard

    /** The recognizer could not run (no microphone permission, engine error). */
    data object Unavailable : Heard
}

/** Speech to text for one turn; [onPartial] gets the text so far. */
interface Listener {
    suspend fun listen(onPartial: (String) -> Unit): Heard

    fun stop() = Unit

    fun release() = Unit
}

/**
 * Pleos SpeechToText 3.3.1 in on-device mode (no app registration, like the TTS). One recognition per
 * [listen]: `request()` starts it, the final `onUpdated(text, true)` or the end of recognition settles it.
 * Needs android.permission.RECORD_AUDIO, asked the first time the driver presses "말하기".
 */
class PleosListener(context: Context) : Listener {
    private val stt = SpeechToText(context.applicationContext, Mode.ON_DEVICE)
    private val ready = CompletableDeferred<Boolean>()
    @Volatile private var turn: CompletableDeferred<Heard>? = null
    @Volatile private var partial: ((String) -> Unit)? = null
    @Volatile private var last = ""

    private val listener = object : ResultListener {
        override fun onUpdated(text: String, isFinal: Boolean) {
            last = text
            partial?.invoke(text)
            if (isFinal) turn?.complete(if (text.isBlank()) Heard.Silence else Heard.Text(text.trim()))
        }

        override fun onUpdatedEpdData(start: Long, end: Long) = Unit

        override fun onStartedRecognition() = Unit

        override fun onEndedRecognition() {
            turn?.complete(if (last.isBlank()) Heard.Silence else Heard.Text(last.trim()))
        }

        override fun onError(error: ErrorType) {
            turn?.complete(if (error == ErrorType.TIMEOUT) Heard.Silence else Heard.Unavailable)
        }

        override fun onReady() = Unit

        override fun onUpdatedRms(rms: Double) = Unit
    }

    init {
        runCatching {
            stt.initialize(object : OnInitializeListener {
                override fun onSuccess() {
                    runCatching { stt.setLocale(Locale.KOREA) }
                    ready.complete(true)
                }

                override fun onFailure(error: ErrorType) {
                    ready.complete(false)
                }
            })
            stt.addListener(listener)
        }.onFailure { ready.complete(false) }
    }

    override suspend fun listen(onPartial: (String) -> Unit): Heard {
        val initialized = withTimeoutOrNull(INIT_LIMIT_MS) { ready.await() } ?: false
        if (!initialized) return Heard.Unavailable
        val wait = CompletableDeferred<Heard>()
        last = ""
        partial = onPartial
        turn = wait
        if (runCatching { stt.request() }.isFailure) return Heard.Unavailable
        val heard = withTimeoutOrNull(TURN_LIMIT_MS) { wait.await() }
        if (heard == null) runCatching { stt.stop() }
        partial = null
        return heard ?: if (last.isBlank()) Heard.Silence else Heard.Text(last.trim())
    }

    override fun stop() {
        runCatching { stt.stop() }
        turn?.complete(Heard.Silence)
    }

    override fun release() {
        runCatching { stt.removeListener(listener) }
        runCatching { stt.release() }
    }

    private companion object {
        const val INIT_LIMIT_MS = 5_000L
        const val TURN_LIMIT_MS = 15_000L
    }
}
