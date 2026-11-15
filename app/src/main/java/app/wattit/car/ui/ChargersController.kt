package app.wattit.car.ui

import app.wattit.car.car.CarSource
import app.wattit.car.car.NaviPlace
import app.wattit.car.car.NaviResult
import app.wattit.car.car.NaviSource
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LatLng
import app.wattit.car.data.RouteChargersRequest
import app.wattit.car.domain.ChargerFilter
import app.wattit.car.domain.ChargerText
import app.wattit.car.domain.ChargersState
import app.wattit.car.domain.RouteState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ChargersUi(
    val state: ChargersState = ChargersState.Loading,
    val filter: ChargerFilter = ChargerFilter(),
    val selected: Int = 0,
    val navi: NaviResult? = null,
)

/**
 * Screen 08: `GET /api/chargers` around the car. Position from Pleos FusedLocation when allowed, else the
 * navigation's current location. Every list item is the server's; the free count and top output are read off
 * the server's charger list for that station. Not retried on its own (the driver asked; guide section 4).
 */
class ChargersController(
    private val scope: CoroutineScope,
    private val location: suspend () -> LatLng?,
    private val chargersCall: suspend (lat: Double, lng: Double, radiusM: Int, availableOnly: Boolean, minKw: Double?) -> HttpResult,
    private val navi: NaviSource,
) {
    private val _ui = MutableStateFlow(ChargersUi())
    val ui: StateFlow<ChargersUi> = _ui.asStateFlow()

    private var job: Job? = null
    private var asked = false

    /** Load around the car. [locationRefused] marks that the driver refused the location permission. */
    fun load(locationRefused: Boolean = asked) {
        asked = locationRefused
        job?.cancel()
        _ui.value = _ui.value.copy(state = ChargersState.Loading, navi = null)
        job = scope.launch {
            val at = location()
            if (at == null) {
                _ui.value = _ui.value.copy(state = ChargersState.NoLocation(asked))
                return@launch
            }
            val filter = _ui.value.filter
            val state = ChargerText.parseStations(chargersCall(at.lat, at.lng, RADIUS_M, filter.availableOnly, filter.minKw))
            _ui.value = _ui.value.copy(state = state, selected = 0)
        }
    }

    fun setFilter(filter: ChargerFilter) {
        if (filter == _ui.value.filter) return
        _ui.value = _ui.value.copy(filter = filter)
        load()
    }

    fun select(index: Int) {
        _ui.value = _ui.value.copy(selected = index, navi = null)
    }

    /** "길 안내": ask the navigation to guide to the selected station. */
    fun guide() {
        val station = (_ui.value.state as? ChargersState.Ready)?.stations?.getOrNull(_ui.value.selected) ?: return
        val place = NaviPlace(station.stationId, station.name, LatLng(station.lat, station.lng), station.address.orEmpty())
        scope.launch {
            val result = navi.navigate(place)
            _ui.value = _ui.value.copy(navi = result)
        }
    }

    companion object {
        const val RADIUS_M = 10_000
    }
}

data class RouteUi(val state: RouteState = RouteState.Hidden, val selected: Int = -1, val navi: NaviResult? = null)

/**
 * Screen 07: `POST /api/car/chargers/along-route` with the navigation's destination, current location,
 * waypoints (RoutePointType.WAYPOINT only), arrival battery and distance left, plus the car's efficiency.
 */
class RouteController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val navi: NaviSource,
    private val fallbackLocation: suspend () -> LatLng?,
    private val routeCall: suspend (RouteChargersRequest) -> HttpResult,
) {
    private val _ui = MutableStateFlow(RouteUi())
    val ui: StateFlow<RouteUi> = _ui.asStateFlow()
    private var job: Job? = null

    fun open() {
        job?.cancel()
        _ui.value = RouteUi(RouteState.Loading)
        job = scope.launch {
            val destination = navi.destination()
            val origin = navi.currentLocation() ?: fallbackLocation()
            if (destination == null || origin == null) {
                _ui.value = RouteUi(RouteState.NoRoute)
                return@launch
            }
            val reading = car.read()
            val soc = reading.socPercent
            if (soc == null) {
                _ui.value = RouteUi(RouteState.NoCar)
                return@launch
            }
            val trip = navi.trip(destination)
            val request = RouteChargersRequest(
                origin = origin,
                destination = destination.at,
                routePoints = trip?.waypoints.orEmpty(),
                socNow = soc,
                arrivalSoc = trip?.arrivalSoc?.toDouble(),
                remainDistanceM = destination.remainDistanceM?.takeIf { it in 1..3_000_000 },
                efficiencyKmPerKwh = car.efficiencyKmPerKwh(),
                batteryCapacityWh = reading.capacityWh?.takeIf { it in 1000..1_000_000 },
            )
            val result = routeCall(request)
            val response = ChargerText.parseRoute(result)
            _ui.value = if (response == null) {
                RouteUi(RouteState.Failed(ChargerText.failure(result)))
            } else {
                RouteUi(
                    RouteState.Ready(response, destination.name, destination.remainDistanceM, trip?.arrivalSoc, soc),
                    selected = ChargerText.recommended(response),
                )
            }
        }
    }

    /** "다른 충전소": the next station in route order. */
    fun next() {
        val ready = _ui.value.state as? RouteState.Ready ?: return
        val count = ready.response.chargers.size
        if (count < 2) return
        _ui.value = _ui.value.copy(selected = (_ui.value.selected + 1) % count, navi = null)
    }

    fun select(index: Int) {
        _ui.value = _ui.value.copy(selected = index, navi = null)
    }

    /** "경유지로 추가": the selected station as the first waypoint. */
    fun addWaypoint() {
        val ready = _ui.value.state as? RouteState.Ready ?: return
        val action = ChargerText.waypoint(ready.response, _ui.value.selected) ?: return
        val lat = action.lat ?: return
        val lng = action.lng ?: return
        val place = NaviPlace(action.stationId.orEmpty(), action.name.orEmpty(), LatLng(lat, lng), action.address.orEmpty())
        scope.launch {
            val result = navi.addWaypoint(place)
            _ui.value = _ui.value.copy(navi = result)
        }
    }

    fun close() {
        job?.cancel()
        _ui.value = RouteUi()
    }
}
