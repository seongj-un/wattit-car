package app.wattit.car.car

import android.content.Context
import ai.pleos.playground.location.fused.FusedLocation
import ai.pleos.playground.location.fused.listener.FusedLocationListener
import ai.pleos.playground.location.fused.model.LocationData
import ai.pleos.playground.navi.constants.RoutePointType
import ai.pleos.playground.navi.constants.WaypointIndex
import ai.pleos.playground.navi.data.CurrentLocationInfo
import ai.pleos.playground.navi.data.DestinationInfo
import ai.pleos.playground.navi.constants.NaviErrorCode
import ai.pleos.playground.navi.data.RouteStartInfo
import ai.pleos.playground.navi.data.WaypointChangedInfo
import ai.pleos.playground.navi.data.RequestWaypointInfo
import ai.pleos.playground.navi.data.RouteInfo
import ai.pleos.playground.navi.data.TripInfo
import ai.pleos.playground.navi.data.TripRequest
import ai.pleos.playground.navi.helper.NaviHelper
import ai.pleos.playground.navi.helper.listener.NaviHelperEventListener
import app.wattit.car.data.LatLng
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The navigation's destination. */
data class Destination(val name: String, val at: LatLng, val remainDistanceM: Int?)

/** What the navigation computed for the route: arrival battery and the waypoints, in order. */
data class Trip(val arrivalSoc: Int?, val waypoints: List<LatLng>)

/** A place to send to the navigation. [address] is empty until the server sends one (BE-13). */
data class NaviPlace(val id: String, val name: String, val at: LatLng, val address: String)

/** The navigation's answer to a guide or waypoint request. */
enum class NaviResult {
    /** The navigation started the route or changed the waypoints. */
    DONE,

    /** Asked, but no answer within the limit. */
    ASKED,

    /** The request failed (no permission, the navigation's error); the driver searches in the navigation. */
    FAILED,
}

/** What the navigation knows about the current route, and what it can be asked to do. */
interface NaviSource {
    /** Distance left to the destination in metres, or null without a route. */
    suspend fun remainDistanceM(): Int? = destination()?.remainDistanceM

    suspend fun destination(): Destination? = null

    suspend fun currentLocation(): LatLng? = null

    suspend fun trip(to: Destination): Trip? = null

    /** Asks the navigation to guide to [place]. */
    suspend fun navigate(place: NaviPlace): NaviResult = NaviResult.FAILED

    /** Asks the navigation to add [place] as the first waypoint. */
    suspend fun addWaypoint(place: NaviPlace): NaviResult = NaviResult.FAILED

    fun release() = Unit
}

/**
 * Pleos NaviHelper. Reading needs pleos.car.permission.NAVI_ROUTE, guiding and waypoints NAVI_ROUTE_SEARCH
 * (both normal). Answers come through one listener, so each query waits for its callback with a short limit
 * and gives null when the navigation does not answer (no route).
 */
class PleosNavi(context: Context) : NaviSource {
    private val navi = NaviHelper(context.applicationContext)
    @Volatile private var destinationWait: CompletableDeferred<DestinationInfo?>? = null
    @Volatile private var locationWait: CompletableDeferred<CurrentLocationInfo?>? = null
    @Volatile private var tripWait: CompletableDeferred<TripInfo?>? = null
    @Volatile private var actionWait: CompletableDeferred<NaviResult>? = null

    private val listener = object : NaviHelperEventListener {
        override fun onDestinationInfo(destinationInfo: DestinationInfo) {
            destinationWait?.complete(destinationInfo)
        }

        override fun onCurrentLocationInfo(currentLocationInfo: CurrentLocationInfo) {
            locationWait?.complete(currentLocationInfo)
        }

        override fun onTripInfo(tripInfo: TripInfo) {
            tripWait?.complete(tripInfo)
        }

        override fun onRouteStarted(routeStartInfo: RouteStartInfo) {
            actionWait?.complete(NaviResult.DONE)
        }

        override fun onWaypointChanged(waypointChangedInfo: WaypointChangedInfo) {
            actionWait?.complete(NaviResult.DONE)
        }

        override fun onError(errorCode: NaviErrorCode) {
            // Errors are not tied to a request; one while a guide or waypoint request waits is taken as its answer.
            actionWait?.complete(NaviResult.FAILED)
        }
    }

    init {
        runCatching {
            navi.initialize()
            navi.addListener(listener)
        }
    }

    override suspend fun destination(): Destination? {
        val wait = CompletableDeferred<DestinationInfo?>().also { destinationWait = it }
        if (runCatching { navi.getDestinationInfo() }.isFailure) return null
        val info = withTimeoutOrNull(ANSWER_LIMIT_MS) { wait.await() } ?: return null
        if (!validLatLng(info.latitude, info.longitude)) return null
        // The source comment calls remainDistance the distance "to the waypoint"; that it is the destination's
        // is to be confirmed on a car (car app guide, section 6).
        return Destination(info.name, LatLng(info.latitude, info.longitude), info.remainDistance.takeIf { it > 0 })
    }

    override suspend fun currentLocation(): LatLng? {
        val wait = CompletableDeferred<CurrentLocationInfo?>().also { locationWait = it }
        if (runCatching { navi.getCurrentLocationInfo() }.isFailure) return null
        val info = withTimeoutOrNull(ANSWER_LIMIT_MS) { wait.await() } ?: return null
        return LatLng(info.latitude, info.longitude).takeIf { validLatLng(it.lat, it.lng) }
    }

    override suspend fun trip(to: Destination): Trip? {
        val wait = CompletableDeferred<TripInfo?>().also { tripWait = it }
        val request = TripRequest(latitude = to.at.lat, longitude = to.at.lng, poiId = "", poiName = to.name, poiSubId = null)
        if (runCatching { navi.requestTrip(request) }.isFailure) return null
        val info = withTimeoutOrNull(ANSWER_LIMIT_MS) { wait.await() } ?: return null
        // Only waypoints: origin and destination are sent separately (car app guide, section 2).
        val waypoints = info.summary.routePoints
            .filter { it.pointType == RoutePointType.WAYPOINT && validLatLng(it.latitude, it.longitude) }
            .map { LatLng(it.latitude, it.longitude) }
            .take(MAX_ROUTE_POINTS)
        return Trip(info.estimatedSocAtDest.takeIf { it in 0..100 }, waypoints)
    }

    override suspend fun navigate(place: NaviPlace): NaviResult = act {
        // Named arguments: displayLatitude/displayLongitude follow longitude in the constructor.
        navi.requestRoute(
            RouteInfo(
                latitude = place.at.lat,
                longitude = place.at.lng,
                poiName = place.name,
                poiId = place.id,
                address = place.address,
                poiSubId = "",
            ),
        )
    }

    override suspend fun addWaypoint(place: NaviPlace): NaviResult = act {
        navi.addWaypoint(
            RequestWaypointInfo(
                latitude = place.at.lat,
                longitude = place.at.lng,
                poiName = place.name,
                waypointIndex = WaypointIndex.FIRST,
                poiId = place.id,
                address = place.address,
                poiSubId = "",
            ),
        )
    }

    private suspend fun act(request: () -> Unit): NaviResult {
        val wait = CompletableDeferred<NaviResult>().also { actionWait = it }
        if (runCatching(request).isFailure) return NaviResult.FAILED
        return withTimeoutOrNull(ACTION_LIMIT_MS) { wait.await() } ?: NaviResult.ASKED
    }

    override fun release() {
        runCatching { navi.removeListener(listener) }
        runCatching { navi.release() }
    }

    private companion object {
        const val ANSWER_LIMIT_MS = 3_000L
        const val ACTION_LIMIT_MS = 5_000L
        const val MAX_ROUTE_POINTS = 50
    }
}

/** Pleos FusedLocation (pleos.car.permission.FUSED_LOCATION, dangerous): the last known position. */
class PleosLocation(context: Context) {
    private val fused = FusedLocation(context.applicationContext)

    init {
        runCatching { fused.initialize() }
    }

    suspend fun last(): LatLng? {
        val wait = CompletableDeferred<LocationData?>()
        val started = runCatching {
            fused.getLastKnownLocation(object : FusedLocationListener {
                override fun onChanged(location: LocationData?) {
                    wait.complete(location)
                }

                override fun onError(exception: Exception) {
                    wait.complete(null)
                }
            })
        }
        if (started.isFailure) return null
        val data = withTimeoutOrNull(3_000L) { wait.await() } ?: return null
        return LatLng(data.latitude, data.longitude).takeIf { validLatLng(it.lat, it.lng) }
    }

    fun release() {
        runCatching { fused.release() }
    }
}

internal fun validLatLng(lat: Double, lng: Double) =
    lat.isFinite() && lng.isFinite() && lat in -85.0..85.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)
