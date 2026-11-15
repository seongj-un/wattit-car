package app.wattit.car.ui

import app.wattit.car.car.Heard
import app.wattit.car.car.Listener
import app.wattit.car.car.NaviPlace
import app.wattit.car.car.NaviResult
import app.wattit.car.car.NaviSource
import app.wattit.car.car.ReadingProgress
import app.wattit.car.car.Speaker
import app.wattit.car.data.ApiJson
import app.wattit.car.data.CarAction
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LatLng
import app.wattit.car.data.VoiceContext
import app.wattit.car.data.VoiceRequest
import app.wattit.car.data.VoiceTurn
import app.wattit.car.domain.BriefingText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class VoicePhase { HIDDEN, IDLE, LISTENING, THINKING, SPEAKING }

/** One exchange for the "이전 대화" list. */
data class Exchange(val driver: String?, val wattit: String)

data class VoiceUi(
    val phase: VoicePhase = VoicePhase.HIDDEN,
    /** What the recognizer has so far while listening. */
    val partial: String = "",
    /** The driver's last words and the answer to them. */
    val heard: String? = null,
    val answer: String? = null,
    /** The last set_reservation action: start and end for the car's own reservation screen. */
    val reservation: CarAction? = null,
    /** A navigate or add_waypoint action waiting for the driver's yes. */
    val place: CarAction? = null,
    val navi: NaviResult? = null,
    /** A short line about what went wrong (nothing heard, offline), shown under the answer. */
    val notice: String? = null,
    val previous: List<Exchange> = emptyList(),
)

object VoiceText {
    private val yes = setOf(
        "응", "응응", "어응", "네", "넵", "예", "그래", "그래요", "좋아", "좋아요", "맞아", "맞아요", "네맞아요", "응맞아",
        "넣어줘", "넣어주세요", "응넣어줘", "네넣어주세요", "안내해줘", "안내해주세요", "그렇게해줘", "그렇게해주세요", "부탁해", "부탁해요",
    )

    /**
     * The whole answer is a yes. "어" (hesitation) and "그럼" are not, and anything added ("응 근데 다른 데")
     * makes it a new request for the server, as the server reads agreement.
     */
    fun agrees(text: String): Boolean = text.filter { it.isLetterOrDigit() } in yes

    /** The server's history limit: the last 6 turns, oldest first. */
    fun trimmed(history: List<VoiceTurn>): List<VoiceTurn> = history.takeLast(6)

    /** The question that ends a spoken answer opens the microphone again. */
    fun endsWithQuestion(speech: String): Boolean = BriefingText.sentences(speech).lastOrNull()?.trim()?.endsWith("?") == true
}

/**
 * Screen 10: Pleos SpeechToText → `POST /api/car/voice` → TTS. Actions: set_reservation is shown for the
 * driver to enter in the car's reservation screen; navigate and add_waypoint wait for a yes (said or pressed)
 * and go to NaviHelper; ask, or a pending place with a question, opens the microphone right after the answer.
 * 429 and 501 read the server's sentence; after a 501 the voice button is hidden.
 */
class VoiceController(
    private val scope: CoroutineScope,
    private val listener: Listener,
    private val speaker: Speaker,
    private val authed: suspend (suspend (String) -> HttpResult) -> HttpResult?,
    private val voiceCall: suspend (VoiceRequest, String) -> HttpResult,
    private val context: suspend () -> VoiceContext?,
    private val navi: NaviSource,
    private val offerSaving: (String?) -> Unit = {},
) {
    private val _ui = MutableStateFlow(VoiceUi())
    val ui: StateFlow<VoiceUi> = _ui.asStateFlow()

    /** False after the server said voice is not set up (501): the button goes away. */
    private val _available = MutableStateFlow(true)
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private var history: List<VoiceTurn> = emptyList()
    private var job: Job? = null

    /** "말하기": open the screen and listen; with a [trigger] the server speaks first (arrival briefing). */
    fun open(trigger: String? = null) {
        history = emptyList()
        _ui.value = VoiceUi(phase = VoicePhase.IDLE)
        job?.cancel()
        job = scope.launch { if (trigger != null) send(null, trigger) else listen() }
    }

    /** "다시 말하기". */
    fun listenAgain() {
        if (_ui.value.phase == VoicePhase.HIDDEN) return
        job?.cancel()
        speaker.stop()
        job = scope.launch { listen() }
    }

    /** The driver pressed the place button instead of saying yes. */
    fun accept() {
        job?.cancel()
        listener.stop()
        job = scope.launch { act(null) }
    }

    fun close() {
        job?.cancel()
        listener.stop()
        speaker.stop()
        history = emptyList()
        _ui.value = VoiceUi()
    }

    private suspend fun listen() {
        _ui.value = _ui.value.copy(phase = VoicePhase.LISTENING, partial = "", notice = null)
        when (val heard = listener.listen { text -> _ui.value = _ui.value.copy(partial = text) }) {
            is Heard.Text -> handle(heard.value)
            Heard.Silence -> idle("말씀을 듣지 못했어요. \"다시 말하기\"를 눌러 주세요.")
            Heard.Unavailable -> idle("음성 인식을 쓸 수 없어요. 마이크 권한을 확인해 주세요.")
        }
    }

    private suspend fun handle(text: String) {
        if (_ui.value.place != null && VoiceText.agrees(text)) {
            act(text)
        } else {
            send(text, null)
        }
    }

    /** Runs the pending navigate/add_waypoint; says what the navigation answered. */
    private suspend fun act(said: String?) {
        val action = _ui.value.place ?: return
        val lat = action.lat
        val lng = action.lng
        val result = if (lat == null || lng == null) {
            NaviResult.FAILED
        } else {
            val place = NaviPlace(action.stationId.orEmpty(), action.name.orEmpty(), LatLng(lat, lng), action.address.orEmpty())
            if (action.type == "navigate") navi.navigate(place) else navi.addWaypoint(place)
        }
        val guide = action.type == "navigate"
        val line = when (result) {
            NaviResult.DONE -> if (guide) "길 안내를 시작했어요." else "경유지로 넣었어요."
            NaviResult.ASKED -> if (guide) "내비에 길 안내를 요청했어요." else "내비에 경유지 추가를 요청했어요."
            NaviResult.FAILED -> "내비에 넣지 못했어요. 내비에서 직접 검색해 주세요."
        }
        _ui.value = _ui.value.copy(
            heard = said ?: _ui.value.heard,
            answer = line,
            place = null,
            navi = result,
            previous = _ui.value.previous + Exchange(said, line),
        )
        speak(line)
        _ui.value = _ui.value.copy(phase = VoicePhase.IDLE)
    }

    private suspend fun send(text: String?, trigger: String?) {
        _ui.value = _ui.value.copy(phase = VoicePhase.THINKING, heard = text ?: _ui.value.heard, partial = "", notice = null)
        val car = context()
        if (car == null) {
            idle("배터리 정보를 읽지 못해 물어볼 수 없어요.")
            return
        }
        val request = VoiceRequest(text = text, trigger = trigger, history = VoiceText.trimmed(history), context = car)
        val result = authed { token -> voiceCall(request, token) }
        val response = (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseVoice(it.body) }.getOrNull() }
        if (response == null) {
            refused(result)
            return
        }
        history = VoiceText.trimmed(history + listOfNotNull(text?.let { VoiceTurn("driver", it) }, VoiceTurn("wattit", response.speech)))
        offerSaving(response.savingId)
        val place = response.actions.firstOrNull { it.type == "navigate" || it.type == "add_waypoint" }
        _ui.value = _ui.value.copy(
            answer = response.speech,
            reservation = response.actions.firstOrNull { it.type == "set_reservation" } ?: _ui.value.reservation,
            place = place,
            navi = null,
            previous = _ui.value.previous + Exchange(text, response.speech),
        )
        speak(response.speech)
        val asks = response.actions.any { it.type == "ask" } || (place != null && VoiceText.endsWithQuestion(response.speech))
        if (asks) listen() else _ui.value = _ui.value.copy(phase = VoicePhase.IDLE)
    }

    private suspend fun refused(result: HttpResult?) {
        val status = result as? HttpResult.Status
        val sentence = status?.takeIf { it.code == 429 || it.code == 501 }
            ?.let { runCatching { ApiJson.parseVoiceRefusal(it.body) }.getOrNull() }
            ?.let { it.speech ?: it.detail }
        if (sentence != null) {
            if (status.code == 501) _available.value = false
            _ui.value = _ui.value.copy(answer = sentence, place = null)
            speak(sentence)
            _ui.value = _ui.value.copy(phase = VoicePhase.IDLE)
            return
        }
        idle(
            when (tokenFailure(result)) {
                TokenFailure.NO_TOKEN -> "기기를 등록하지 못해 음성 대화를 쓸 수 없어요."
                TokenFailure.OFFLINE -> "서버에 닿지 않아요. 인터넷 연결을 확인해 주세요."
                TokenFailure.SERVER -> "지금은 대답하기 어려워요. 잠시 후 다시 말씀해 주세요."
            },
        )
    }

    private fun idle(notice: String) {
        _ui.value = _ui.value.copy(phase = VoicePhase.IDLE, partial = "", notice = notice)
    }

    /** Reads [text] and returns when it is done (or the engine fails or takes too long). */
    private suspend fun speak(text: String) {
        _ui.value = _ui.value.copy(phase = VoicePhase.SPEAKING)
        val done = CompletableDeferred<Unit>()
        speaker.speakSentences(BriefingText.sentences(text)) { progress ->
            if (progress == ReadingProgress.Done || progress == ReadingProgress.Unavailable) done.complete(Unit)
        }
        withTimeoutOrNull(SPEAK_LIMIT_MS) { done.await() }
    }

    private companion object {
        const val SPEAK_LIMIT_MS = 30_000L
    }
}
