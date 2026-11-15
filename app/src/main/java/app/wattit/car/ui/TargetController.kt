package app.wattit.car.ui

import app.wattit.car.car.CarSource
import app.wattit.car.car.NaviSource
import app.wattit.car.data.ChargeTargetRequest
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.HttpResult
import app.wattit.car.domain.TargetState
import app.wattit.car.domain.TargetText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Screen 03: `POST /api/car/charge-target`. Efficiency comes from the car, the next trip from the navigation's
 * distance left, or from the distance the driver picks. `soc_now` is sent only when the car is in P (the
 * guide: not while driving). The result feeds `car/plan` as `soc_target` for this plan only.
 */
class TargetController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val navi: NaviSource,
    private val isParked: suspend () -> Boolean?,
    private val targetCall: suspend (ChargeTargetRequest) -> HttpResult,
    private val setup: () -> ChargingSetup,
) {
    private val _state = MutableStateFlow<TargetState>(TargetState.Hidden)
    val state: StateFlow<TargetState> = _state.asStateFlow()

    private var job: Job? = null
    private var pickedKm: Double? = null
    private var naviKm: Double? = null

    /** Open the screen: distance from the navigation if there is a route. */
    fun open() {
        pickedKm = null
        load(askNavi = true)
    }

    /** The driver picked a distance (or null for "모름"). */
    fun pickDistance(km: Double?) {
        pickedKm = km
        naviKm = null
        load(askNavi = false)
    }

    fun retry() = load(askNavi = false)

    fun close() {
        job?.cancel()
        _state.value = TargetState.Hidden
    }

    private fun load(askNavi: Boolean) {
        job?.cancel()
        _state.value = TargetState.Loading
        job = scope.launch {
            val reading = car.read()
            val capacity = reading.capacityWh?.takeIf { it > 0 }
            if (capacity == null) {
                _state.value = TargetState.NoCar
                return@launch
            }
            if (askNavi) {
                // Metres to km with one decimal, as the server reads it back ("128.8km").
                naviKm = navi.remainDistanceM()?.let { ((it / 100.0).roundToInt() / 10.0).takeIf { km -> km > 0 && km <= 3000 } }
            }
            val km = pickedKm ?: naviKm
            val efficiency = car.efficiencyKmPerKwh()
            val soc = reading.socPercent?.takeIf { isParked() == true }
            val result = targetCall(ChargeTargetRequest(capacity, efficiency, km, soc))
            val response = TargetText.parse(result)
            _state.value = if (response == null) {
                TargetState.Failed(offline = result is HttpResult.Failed)
            } else {
                TargetState.Ready(response, km, tripFromNavi = pickedKm == null && km != null, efficiency, reading.socPercent, setup().socTarget)
            }
        }
    }
}
