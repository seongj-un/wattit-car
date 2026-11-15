package app.wattit.car.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import ai.pleos.playground.tts.TextToSpeech
import ai.pleos.playground.tts.constant.ErrorType
import ai.pleos.playground.tts.constant.Mode
import ai.pleos.playground.tts.listener.EventListener
import ai.pleos.playground.tts.listener.OnInitializeListener

/** Where reading a list of sentences is. */
sealed interface ReadingProgress {
    data class Reading(val index: Int) : ReadingProgress
    data object Done : ReadingProgress

    /** The voice engine could not start or failed; the sentences stay on screen. */
    data object Unavailable : ReadingProgress
}

interface Speaker {
    fun speak(text: String)

    /** Reads [sentences] one after another and reports which one is being read. */
    fun speakSentences(sentences: List<String>, onProgress: (ReadingProgress) -> Unit) {
        speak(sentences.joinToString(" "))
        onProgress(ReadingProgress.Done)
    }

    fun stop() = Unit

    fun release()
}

/**
 * Pleos TextToSpeech in ON_DEVICE mode (no app registration). Text queued before the engine is ready
 * is spoken once it is; a failed engine stays silent, because the same sentences are on screen.
 *
 * Sentence lists are read one sentence per `speak` call, moving on at the SDK's `onDone`. If `onDone`
 * does not come (it is not documented when it fires), the next sentence starts after a generous
 * estimate of the sentence's length, so the highlight never stays on one sentence for good.
 */
class PleosSpeaker(context: Context) : Speaker {
    private val tts = TextToSpeech(context.applicationContext, Mode.ON_DEVICE)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var ready = false
    private var failed = false
    private var pending: String? = null

    private var sentences: List<String> = emptyList()
    private var index = 0
    private var generation = 0
    private var progress: ((ReadingProgress) -> Unit)? = null

    private val events = object : EventListener {
        override fun onStart() = Unit
        override fun onReady() = Unit
        override fun onDone() = advance(expected = null)
        override fun onError(error: ErrorType) = fail()
        override fun onStop() = Unit
        override fun onUpdatedRms(rms: Double) = Unit
    }

    init {
        runCatching { tts.addEventListener(events) }
        val started = runCatching {
            tts.initialize(object : OnInitializeListener {
                override fun onSuccess() {
                    val (text, readList) = synchronized(lock) {
                        ready = true
                        (pending.also { pending = null }) to (progress != null)
                    }
                    text?.let { say(it) }
                    if (readList) sayCurrent()
                }

                override fun onFailure(error: ErrorType) {
                    synchronized(lock) {
                        failed = true
                        pending = null
                    }
                    fail()
                }
            })
        }
        if (started.isFailure) synchronized(lock) { failed = true }
    }

    override fun speak(text: String) {
        val now = synchronized(lock) {
            generation++
            progress = null
            if (!ready) pending = text
            ready
        }
        if (now) say(text)
    }

    override fun speakSentences(sentences: List<String>, onProgress: (ReadingProgress) -> Unit) {
        val start = synchronized(lock) {
            generation++
            pending = null
            if (failed || sentences.isEmpty()) {
                progress = null
                null
            } else {
                this.sentences = sentences
                index = 0
                progress = onProgress
                ready
            }
        }
        when (start) {
            null -> onProgress(if (sentences.isEmpty()) ReadingProgress.Done else ReadingProgress.Unavailable)
            true -> sayCurrent()
            false -> onProgress(ReadingProgress.Reading(0))
        }
    }

    private fun sayCurrent() {
        val (text, at, gen, callback) = synchronized(lock) {
            val callback = progress ?: return
            Quad(sentences[index], index, generation, callback)
        }
        callback(ReadingProgress.Reading(at))
        say(text)
        // Fallback when onDone never comes: about 0.2 s per character plus 4 s.
        main.postDelayed({ advance(expected = gen to at) }, text.length * 200L + 4_000L)
    }

    /** Next sentence after onDone, or after the fallback timer for the sentence it was set for. */
    private fun advance(expected: Pair<Int, Int>?) {
        val next = synchronized(lock) {
            val callback = progress ?: return
            if (expected != null && (expected.first != generation || expected.second != index)) return
            index++
            if (index < sentences.size) {
                true
            } else {
                progress = null
                callback(ReadingProgress.Done)
                false
            }
        }
        if (next) {
            synchronized(lock) { generation++ }
            sayCurrent()
        }
    }

    private fun fail() {
        val callback = synchronized(lock) { progress.also { progress = null } }
        callback?.invoke(ReadingProgress.Unavailable)
    }

    private fun say(text: String) {
        runCatching { tts.speak(text, true) }.onFailure { fail() }
    }

    override fun stop() {
        synchronized(lock) {
            generation++
            progress = null
            pending = null
        }
        runCatching { tts.stop() }
    }

    override fun release() {
        stop()
        main.removeCallbacksAndMessages(null)
        runCatching { tts.removeEventListener(events) }
        runCatching { tts.release() }
    }

    private data class Quad(val text: String, val index: Int, val generation: Int, val callback: (ReadingProgress) -> Unit)
}
