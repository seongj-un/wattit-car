package app.wattit.car.domain

import app.wattit.car.data.ApiJson
import app.wattit.car.data.CarAction
import app.wattit.car.data.HttpResult
import app.wattit.car.data.RouteChargersResponse
import app.wattit.car.data.StationOut
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Why a charger list could not be shown. */
enum class ChargerFailure { OFFLINE, COLLECTING, NOT_READY, SERVER }

/** Screen 08's filters: free chargers only, and 50 kW or more. */
data class ChargerFilter(val availableOnly: Boolean = true, val fastOnly: Boolean = true) {
    val minKw: Double? get() = if (fastOnly) 50.0 else null
}

sealed interface ChargersState {
    data object Loading : ChargersState

    /** No position: [asked] is true when the location permission was refused. */
    data class NoLocation(val asked: Boolean) : ChargersState

    /** [note] is the server's reason when an available-only list is empty because of old states. */
    data class Ready(val stations: List<StationOut>, val note: String?) : ChargersState

    data class Failed(val failure: ChargerFailure) : ChargersState
}

/** Screen 07, free fast chargers along the navigation's route. */
sealed interface RouteState {
    data object Hidden : RouteState
    data object Loading : RouteState

    /** No destination in the navigation, or no position. */
    data object NoRoute : RouteState
    data object NoCar : RouteState

    data class Ready(
        val response: RouteChargersResponse,
        val destination: String,
        val remainDistanceM: Int?,
        val arrivalSoc: Int?,
        val socNow: Int,
    ) : RouteState

    data class Failed(val failure: ChargerFailure) : RouteState
}

object ChargerText {
    private val oneDecimal = DecimalFormat("#,##0.#", DecimalFormatSymbols(Locale.KOREA))

    fun failure(result: HttpResult): ChargerFailure = when {
        result is HttpResult.Failed -> ChargerFailure.OFFLINE
        result is HttpResult.Status && result.code == 503 -> ChargerFailure.COLLECTING
        result is HttpResult.Status && (result.code == 501 || result.code == 404) -> ChargerFailure.NOT_READY
        else -> ChargerFailure.SERVER
    }

    fun parseStations(result: HttpResult): ChargersState {
        if (result !is HttpResult.Ok) return ChargersState.Failed(failure(result))
        val stations = runCatching { ApiJson.parseStations(result.body) }.getOrNull() ?: return ChargersState.Failed(ChargerFailure.SERVER)
        return ChargersState.Ready(stations, result.note)
    }

    /** "1.2km", "850m". */
    fun distance(m: Int): String = if (m < 1000) "${m}m" else oneDecimal.format(m / 1000.0) + "km"

    /** "31%", "12.5%": the server's percent with at most one decimal. */
    fun percent(value: Double): String = oneDecimal.format(value) + "%"

    /** "200kW". */
    fun kw(kw: Double): String = oneDecimal.format(kw) + "kW"

    /** Chargers reported free (status "2") in the server's list for the station. */
    fun freeCount(station: StationOut): Int = station.chargers.count { it.status == "2" }

    /** The station's highest charger output, or null when none is known. */
    fun maxKw(station: StationOut): Double? = station.chargers.mapNotNull { it.capacityKw }.maxOrNull()

    /** "2분 전", or null when the server did not say. */
    fun age(minutes: Int?): String? = minutes?.let { if (it < 180) "${it}분 전" else "${it / 60}시간 전" }

    /** States older than 60 minutes do not count as free on the server either. */
    fun unknownState(station: StationOut): Boolean = (station.statusAgeMin ?: 0) > 60

    /**
     * Index of the station the server recommends: the one in its add_waypoint action, else the guide's rule
     * (first reachable, else first that does not run out, else the first).
     */
    fun recommended(response: RouteChargersResponse): Int {
        val list = response.chargers
        if (list.isEmpty()) return -1
        response.actions.firstOrNull { it.type == "add_waypoint" }?.stationId?.let { id ->
            list.indexOfFirst { it.stationId == id }.takeIf { it >= 0 }?.let { return it }
        }
        list.indexOfFirst { it.reachable != false }.takeIf { it >= 0 }?.let { return it }
        list.indexOfFirst { it.runsOut != true }.takeIf { it >= 0 }?.let { return it }
        return 0
    }

    fun parseRoute(result: HttpResult): RouteChargersResponse? =
        (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseRouteChargers(it.body) }.getOrNull() }

    /** The waypoint action for a station: the server's when it named this one, else its id, name and position. */
    fun waypoint(response: RouteChargersResponse, index: Int): CarAction? {
        val station = response.chargers.getOrNull(index) ?: return null
        return response.actions.firstOrNull { it.type == "add_waypoint" && it.stationId == station.stationId }
            ?: CarAction("add_waypoint", station.stationId, station.name, station.lat, station.lng, address = station.address)
    }
}
