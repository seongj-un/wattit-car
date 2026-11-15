package app.wattit.car.ui

import app.wattit.car.car.CarSource
import app.wattit.car.car.DriveWatcher
import app.wattit.car.car.ReadingProgress
import app.wattit.car.car.Speaker
import app.wattit.car.data.BriefingRequest
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.HttpResult
import app.wattit.car.domain.BriefingState
import app.wattit.car.domain.BriefingText
import app.wattit.car.domain.KST
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime

/** Why the briefing closed: the app decides what to do next from this. */
enum class BriefingEnd { NOTHING_TO_SHOW, CLOSED, SHOW_PLAN, DRIVING }

data class BriefingUi(
    val state: BriefingState = BriefingState.Loading,
    val reading: ReadingProgress? = null,
    /** True once the gear is watched, so "운전을 시작하면 10초 뒤 닫혀요" is a promise the app keeps. */
    val closesWhenDriving: Boolean = false,
)

/**
 * Screen 04: on app start (ignition on), read the car, call `POST /api/car/briefing` once, show it and read
 * the server's sentences aloud one by one. Closes on 닫기, on 예약 값 보기, or 10 s after the gear leaves P.
 * Any failure closes it without a screen of its own ([BriefingEnd.NOTHING_TO_SHOW]); the plan tab has the
 * state screens. The whole load is capped so the skeleton never stays.
 */
class BriefingController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val briefingCall: suspend (BriefingRequest) -> HttpResult,
    private val speaker: Speaker,
    private val drive: DriveWatcher,
    private val onEnd: (BriefingEnd, BriefingState.Ready?) -> Unit,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(KST) },
    private val setup: () -> ChargingSetup = { ChargingSetup() },
) {
    private val _ui = MutableStateFlow(BriefingUi())
    val ui: StateFlow<BriefingUi> = _ui.asStateFlow()

    private var started = false
    private var closeJob: Job? = null

    fun start() {
        if (started) return
        started = true
        scope.launch {
            val ready = withTimeoutOrNull(LOAD_LIMIT_MS) { load() }
            if (ready == null) {
                end(BriefingEnd.NOTHING_TO_SHOW)
                return@launch
            }
            if (_ui.value.state != BriefingState.Loading) return@launch
            _ui.value = _ui.value.copy(state = ready, reading = ReadingProgress.Reading(0))
            speaker.speakSentences(ready.sentences) { progress ->
                if (_ui.value.state is BriefingState.Ready) _ui.value = _ui.value.copy(reading = progress)
            }
            val watching = drive.start { onDriving() }
            if (_ui.value.state is BriefingState.Ready) _ui.value = _ui.value.copy(closesWhenDriving = watching)
        }
    }

    private suspend fun load(): BriefingState.Ready? {
        val reading = car.read()
        val soc = reading.socPercent ?: return null
        val capacity = reading.capacityWh?.takeIf { it > 0 } ?: return null
        val settings = setup()
        val result = briefingCall(
            BriefingRequest(socNow = soc, batteryCapacityWh = capacity, chargerKw = settings.chargerKw, mode = settings.mode),
        )
        return BriefingText.parse(result, clock().withZoneSameInstant(KST).toLocalDate())
    }

    private fun onDriving() {
        scope.launch {
            if (closeJob?.isActive == true) return@launch
            closeJob = launch {
                delay(DRIVING_CLOSE_MS)
                // The voice goes on; only the screen gets out of the way.
                end(BriefingEnd.DRIVING)
            }
        }
    }

    /** 닫기: stop reading and close. */
    fun close() {
        speaker.stop()
        end(BriefingEnd.CLOSED)
    }

    /** 예약 값 보기: stop reading and show the charging plan. */
    fun showPlan() {
        speaker.stop()
        end(BriefingEnd.SHOW_PLAN)
    }

    private fun end(reason: BriefingEnd) {
        val current = _ui.value.state
        if (current == BriefingState.Closed) return
        closeJob?.cancel()
        drive.stop()
        _ui.value = BriefingUi(state = BriefingState.Closed)
        onEnd(reason, current as? BriefingState.Ready)
    }

    companion object {
        /** Token issue plus the briefing call can take two requests' time; never longer than this. */
        const val LOAD_LIMIT_MS = 20_000L
        const val DRIVING_CLOSE_MS = 10_000L
    }
}
