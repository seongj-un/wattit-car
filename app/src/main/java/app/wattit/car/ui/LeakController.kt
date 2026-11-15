package app.wattit.car.ui

import app.wattit.car.car.CarSource
import app.wattit.car.car.ChargingWatcher
import app.wattit.car.car.Speaker
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LeakCheckRequest
import app.wattit.car.domain.LeakInput
import app.wattit.car.domain.LeakState
import app.wattit.car.domain.LeakText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * "돈이 새고 있어요" (05 home, 06 public): `POST /api/car/leak-check` while the car charges.
 *
 * Two ways in. When the car reports `EV_CHARGE_STATE = CHARGING` (after the driver allowed the permission) the
 * check runs on its own and the screen appears only if money is leaking. When the state cannot be read the
 * driver presses "충전 중이에요" and always gets an answer. A public charger needs the payment and charger
 * speed, so it asks first. Every number on the screen is the server's.
 */
class LeakController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val leakCall: suspend (LeakCheckRequest) -> HttpResult,
    private val speaker: Speaker,
    private val charging: ChargingWatcher,
    private val setup: () -> ChargingSetup,
    private val saveSetup: (ChargingSetup) -> Unit,
) {
    private val _state = MutableStateFlow<LeakState>(LeakState.Hidden)
    val state: StateFlow<LeakState> = _state.asStateFlow()

    private val _watching = MutableStateFlow(false)
    /** True while the car's charging state is watched; then the manual button is not needed. */
    val watching: StateFlow<Boolean> = _watching.asStateFlow()

    private var job: Job? = null
    private var manual = false

    /** Start watching the charging state (after the permission is granted). */
    fun watch() {
        scope.launch {
            if (_watching.value) return@launch
            _watching.value = charging.start { scope.launch { onChargingStarted() } }
        }
    }

    /** "충전 중이에요": ask where (and how it pays), then check. */
    fun askNow() {
        manual = true
        _state.value = LeakState.Asking(lastInput())
    }

    /** The driver confirmed where the car is charging. */
    fun check(input: LeakInput) {
        if (!input.complete) {
            _state.value = LeakState.Asking(input)
            return
        }
        val settings = setup()
        saveSetup(settings.copy(place = input.place, payment = input.payment ?: settings.payment, chargerSpeed = input.chargerSpeed ?: settings.chargerSpeed))
        run(input)
    }

    fun retry() {
        val failed = _state.value as? LeakState.Failed ?: return
        run(failed.input)
    }

    fun close() {
        job?.cancel()
        if (_state.value is LeakState.Result) speaker.stop()
        _state.value = LeakState.Hidden
    }

    private fun onChargingStarted() {
        if (_state.value != LeakState.Hidden) return
        manual = false
        val input = lastInput()
        // A public charger needs today's payment and speed, so the driver is asked even when automatic.
        if (input.place == "public") _state.value = LeakState.Asking(input) else run(input)
    }

    private fun lastInput(): LeakInput {
        val settings = setup()
        return if (settings.place == "public") LeakInput("public", settings.payment, settings.chargerSpeed) else LeakInput("home")
    }

    private fun run(input: LeakInput) {
        job?.cancel()
        _state.value = LeakState.Loading(input)
        val shownWhenFine = manual
        job = scope.launch {
            val reading = car.read()
            val soc = reading.socPercent
            val capacity = reading.capacityWh?.takeIf { it > 0 }
            if (soc == null || capacity == null) {
                _state.value = if (shownWhenFine) LeakState.NoCar else LeakState.Hidden
                return@launch
            }
            if (soc >= 100) {
                _state.value = if (shownWhenFine) LeakState.Full else LeakState.Hidden
                return@launch
            }
            val settings = setup()
            val request = if (input.place == "public") {
                LeakCheckRequest("public", soc, capacity, settings.socTarget, payment = input.payment, chargerSpeed = input.chargerSpeed)
            } else {
                LeakCheckRequest("home", soc, capacity, settings.socTarget, chargerKw = settings.chargerKw, mode = settings.mode)
            }
            val result = leakCall(request)
            val response = LeakText.parse(result)
            if (response == null) {
                _state.value = if (shownWhenFine) LeakState.Failed(input, offline = result is HttpResult.Failed) else LeakState.Hidden
                return@launch
            }
            if (!response.leaking && !shownWhenFine) {
                _state.value = LeakState.Hidden
                return@launch
            }
            _state.value = LeakState.Result(input, response)
            speaker.speak(response.speech)
        }
    }
}
