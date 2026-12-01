package app.wattit.car.ui

import app.wattit.car.car.CarReading
import app.wattit.car.car.CarSource
import app.wattit.car.car.Speaker
import app.wattit.car.data.HttpResult
import app.wattit.car.data.PlanRequest
import app.wattit.car.domain.Departure
import app.wattit.car.domain.KST
import app.wattit.car.domain.PlanResults
import app.wattit.car.domain.PlanState
import app.wattit.car.domain.RetryBackoff
import app.wattit.car.domain.TariffState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/** Screen-wide inputs that are fixed for the first version (shown in the top chips). */
object PlanDefaults {
    const val SOC_TARGET = 80
    const val CHARGER_KW = 7.0
    const val MODE = "self_low"
}

data class ScreenState(
    val car: CarReading? = null,
    val departAt: ZonedDateTime? = null,
    val today: java.time.LocalDate? = null,
    /** When the plan was last asked for; the "cheapest hours ahead" line counts from here. */
    val now: ZonedDateTime? = null,
    val plan: PlanState = PlanState.Loading,
    val tariff: TariffState = TariffState.Loading,
)

/**
 * Reads the car, asks the server for the plan and the two days of hourly prices, and speaks the
 * server's sentence once when asked to ([speakFirstPlan] or [requestSpeech]).
 *
 * When the server cannot be reached (offline, 5xx, not deployed yet) it tries again on its own, but only
 * while the screen is shown ([setVisible]), with the guide's backoff (30 s doubling to 30 min, full jitter).
 */
class PlanController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val planCall: suspend (PlanRequest) -> HttpResult,
    private val timelineCall: suspend (day: String, mode: String) -> HttpResult,
    private val speaker: Speaker,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(KST) },
    private val backoff: RetryBackoff = RetryBackoff(),
    speakFirstPlan: Boolean = true,
) {
    private val _state = MutableStateFlow(ScreenState())
    val state: StateFlow<ScreenState> = _state.asStateFlow()

    private var wantSpeech = speakFirstPlan
    private var spoken = false
    private var visible = false
    private var departOverride: ZonedDateTime? = null
    private var planJob: Job? = null
    private var tariffJob: Job? = null
    private var retryJob: Job? = null
    /** The wait chosen after the last failure; showing the screen again starts this wait over. */
    private var retryDelayMs: Long? = null

    fun start() {
        refreshPlan()
        refreshTariff()
    }

    /** Use this departure (for example the one the ignition briefing assumed) instead of the next 08:00. */
    fun useDeparture(at: ZonedDateTime) {
        departOverride = at
        refreshPlan()
    }

    /** Speak the plan's sentence once: now if a plan is shown, else when the first one arrives. */
    fun requestSpeech() {
        wantSpeech = true
        speakIfWanted(_state.value.plan)
    }

    /** Automatic retries run only while the screen is shown; hiding it stops them. */
    fun setVisible(shown: Boolean) {
        visible = shown
        if (shown) scheduleRetry() else cancelRetry()
    }

    fun refreshPlan() {
        planJob?.cancel()
        planJob = scope.launch {
            val now = clock().withZoneSameInstant(KST)
            val depart = departOverride?.takeIf { it.isAfter(now) } ?: Departure.next(now)
            _state.value = _state.value.copy(plan = PlanState.Loading, departAt = depart, today = now.toLocalDate(), now = now)

            val reading = car.read()
            _state.value = _state.value.copy(car = reading)
            val soc = reading.socPercent
            val capacity = reading.capacityWh
            val plan = when {
                soc == null -> PlanState.VehicleUnavailable
                PlanResults.alreadyCharged(soc, PlanDefaults.SOC_TARGET) -> PlanState.NotNeeded(soc, PlanDefaults.SOC_TARGET)
                capacity == null || capacity <= 0 -> PlanState.CapacityUnknown
                else -> PlanResults.planState(
                    planCall(
                        PlanRequest(
                            socNow = soc,
                            batteryCapacityWh = capacity,
                            socTarget = PlanDefaults.SOC_TARGET,
                            chargerKw = PlanDefaults.CHARGER_KW,
                            plugInAt = Departure.iso(now),
                            departAt = Departure.iso(depart),
                            mode = PlanDefaults.MODE,
                        ),
                    ),
                    socNow = soc,
                    socTarget = PlanDefaults.SOC_TARGET,
                )
            }
            _state.value = _state.value.copy(plan = plan)
            speakIfWanted(plan)
            settled()
        }
    }

    fun refreshTariff() {
        tariffJob?.cancel()
        tariffJob = scope.launch {
            _state.value = _state.value.copy(tariff = TariffState.Loading)
            val today = clock().withZoneSameInstant(KST).toLocalDate()
            val days = listOf(today, today.plusDays(1))
            val results = days.map { day -> async { timelineCall(day.toString(), PlanDefaults.MODE) } }.awaitAll()
            _state.value = _state.value.copy(tariff = PlanResults.tariffState(results))
            settled()
        }
    }

    private fun speakIfWanted(plan: PlanState) {
        if (wantSpeech && !spoken && plan is PlanState.Ready) {
            spoken = true
            speaker.speak(plan.response.speech)
        }
    }

    /** After a request finished: start over on success, or plan the next automatic try. */
    private fun settled() {
        val current = _state.value
        val planRetry = PlanResults.retryable(current.plan)
        val tariffRetry = current.tariff == TariffState.Failed
        if (!planRetry && !tariffRetry) {
            if (current.plan !is PlanState.Loading && current.tariff !is TariffState.Loading) backoff.reset()
            retryDelayMs = null
            cancelRetry()
            return
        }
        if (retryJob?.isActive == true) return
        retryDelayMs = backoff.nextDelayMs()
        scheduleRetry()
    }

    private fun scheduleRetry() {
        if (!visible || retryJob?.isActive == true) return
        val current = _state.value
        val planRetry = PlanResults.retryable(current.plan)
        val tariffRetry = current.tariff == TariffState.Failed
        val wait = retryDelayMs
        if ((!planRetry && !tariffRetry) || wait == null) return
        retryJob = scope.launch {
            delay(wait)
            retryJob = null
            if (!visible) return@launch
            val now = _state.value
            if (PlanResults.retryable(now.plan)) refreshPlan()
            if (now.tariff == TariffState.Failed) refreshTariff()
        }
    }

    private fun cancelRetry() {
        retryJob?.cancel()
        retryJob = null
    }
}
