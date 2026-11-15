package app.wattit.car.ui

import app.wattit.car.car.CarReading
import app.wattit.car.car.CarSource
import app.wattit.car.car.Destination
import app.wattit.car.car.NaviPlace
import app.wattit.car.car.NaviResult
import app.wattit.car.car.NaviSource
import app.wattit.car.car.Trip
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LatLng
import app.wattit.car.data.RouteChargersRequest
import app.wattit.car.domain.ChargerFailure
import app.wattit.car.domain.ChargerFilter
import app.wattit.car.domain.ChargerText
import app.wattit.car.domain.ChargersState
import app.wattit.car.domain.RouteState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screens 07 and 08 with answers from the server's own code (ev-charge-time main) over test charger rows
 * around Daejeon at 2026-11-16 18:00.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChargersControllerTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private val cityHall = LatLng(36.3504, 127.3845)
    private val seoul = Destination("서울역", LatLng(37.5547, 126.9707), 158_000)

    private class FakeNavi(
        val destination: Destination? = null,
        val here: LatLng? = null,
        val trip: Trip? = null,
        val answer: NaviResult = NaviResult.DONE,
    ) : NaviSource {
        val guided = mutableListOf<NaviPlace>()
        val waypoints = mutableListOf<NaviPlace>()
        override suspend fun destination() = destination
        override suspend fun currentLocation() = here
        override suspend fun trip(to: Destination) = trip
        override suspend fun navigate(place: NaviPlace): NaviResult {
            guided += place
            return answer
        }
        override suspend fun addWaypoint(place: NaviPlace): NaviResult {
            waypoints += place
            return answer
        }
    }

    private class FakeCar(val soc: Int?) : CarSource {
        override suspend fun read() = CarReading(soc, 77400, null)
        override suspend fun efficiencyKmPerKwh() = 4.8
        override fun release() = Unit
    }

    private data class Query(val lat: Double, val lng: Double, val radius: Int, val available: Boolean, val minKw: Double?)

    @Test
    fun nearbyAsksForFreeFastChargersAroundTheCar() = runTest {
        val queries = mutableListOf<Query>()
        val navi = FakeNavi()
        val c = ChargersController(this, { cityHall }, { lat, lng, r, a, k -> queries += Query(lat, lng, r, a, k); HttpResult.Ok(res("chargers-fast.json")) }, navi)
        c.load()
        advanceUntilIdle()
        assertEquals(Query(36.3504, 127.3845, 10_000, true, 50.0), queries.single())
        val ready = c.ui.value.state as ChargersState.Ready
        val first = ready.stations.first()
        assertEquals(ready.stations.map { it.distanceM }.sortedBy { it }, ready.stations.map { it.distanceM })
        assertTrue(ready.stations.none { ChargerText.unknownState(it) })
        // The free count and top output come from the server's charger list for the station.
        assertEquals(first.chargers.count { it.status == "2" }, ChargerText.freeCount(first))
        c.guide()
        advanceUntilIdle()
        assertEquals(NaviResult.DONE, c.ui.value.navi)
        val place = navi.guided.single()
        assertEquals(first.stationId, place.id)
        assertEquals(first.address.orEmpty(), place.address)
    }

    @Test
    fun filtersReloadAndAllShowsTheStaleStation() = runTest {
        val queries = mutableListOf<Query>()
        val c = ChargersController(this, { cityHall }, { lat, lng, r, a, k ->
            queries += Query(lat, lng, r, a, k)
            HttpResult.Ok(res(if (a) "chargers-fast.json" else "chargers-all.json"))
        }, FakeNavi())
        c.load()
        advanceUntilIdle()
        c.setFilter(ChargerFilter(availableOnly = false, fastOnly = false))
        advanceUntilIdle()
        assertEquals(Query(36.3504, 127.3845, 10_000, false, null), queries.last())
        val all = (c.ui.value.state as ChargersState.Ready).stations
        val stale = all.single { ChargerText.unknownState(it) }
        assertEquals("대전시청 지하주차장", stale.name)
        assertEquals("74분 전", ChargerText.age(stale.statusAgeMin))
        // Same filter again: no request.
        c.setFilter(ChargerFilter(availableOnly = false, fastOnly = false))
        advanceUntilIdle()
        assertEquals(2, queries.size)
    }

    @Test
    fun emptyBecauseOfOldStatesCarriesTheServerNote() = runTest {
        val note = "충전기 상태 정보가 오래돼 비어 있는지 확인할 수 없어요."
        val c = ChargersController(this, { cityHall }, { _, _, _, _, _ -> HttpResult.Ok(res("chargers-stale-empty.json"), note) }, FakeNavi())
        c.load()
        advanceUntilIdle()
        assertEquals(ChargersState.Ready(emptyList(), note), c.ui.value.state)
    }

    @Test
    fun noPositionSaysWhyAndFailuresAreNamed() = runTest {
        val calls = mutableListOf<Int>()
        val refused = ChargersController(this, { null }, { _, _, _, _, _ -> calls += 1; HttpResult.Ok("[]") }, FakeNavi())
        refused.load(locationRefused = true)
        advanceUntilIdle()
        assertEquals(ChargersState.NoLocation(asked = true), refused.ui.value.state)
        assertTrue(calls.isEmpty())

        val results = listOf(
            HttpResult.Failed(java.io.IOException()) to ChargerFailure.OFFLINE,
            HttpResult.Status(503, "") to ChargerFailure.COLLECTING,
            HttpResult.Status(501, "") to ChargerFailure.NOT_READY,
            HttpResult.Status(500, "") to ChargerFailure.SERVER,
        )
        for ((result, failure) in results) {
            val c = ChargersController(this, { cityHall }, { _, _, _, _, _ -> result }, FakeNavi())
            c.load()
            advanceUntilIdle()
            assertEquals(ChargersState.Failed(failure), c.ui.value.state)
        }
    }

    @Test
    fun aRefusedGuideTellsTheDriverToSearch() = runTest {
        val c = ChargersController(this, { cityHall }, { _, _, _, _, _ -> HttpResult.Ok(res("chargers-fast.json")) }, FakeNavi(answer = NaviResult.FAILED))
        c.load()
        advanceUntilIdle()
        c.select(1)
        c.guide()
        advanceUntilIdle()
        assertEquals(1, c.ui.value.selected)
        assertEquals(NaviResult.FAILED, c.ui.value.navi)
    }

    private val waypoints = listOf(LatLng(36.5465, 127.4385), LatLng(36.7045, 127.3705))

    private fun route(
        scope: kotlinx.coroutines.CoroutineScope,
        navi: FakeNavi,
        soc: Int? = 30,
        answer: (RouteChargersRequest) -> HttpResult,
    ) = RouteController(scope, FakeCar(soc), navi, { null }, { answer(it) })

    @Test
    fun routeSendsTheNavigationsTripAndRecommendsTheServersWaypoint() = runTest {
        val sent = mutableListOf<RouteChargersRequest>()
        val navi = FakeNavi(seoul, cityHall, Trip(8, waypoints))
        val c = route(this, navi) { sent += it; HttpResult.Ok(res("route-need.json")) }
        c.open()
        advanceUntilIdle()
        assertEquals(
            RouteChargersRequest(cityHall, seoul.at, waypoints, 30, 8.0, 158_000, 4.8, 77400),
            sent.single(),
        )
        val ready = c.ui.value.state as RouteState.Ready
        assertEquals(true, ready.response.needCharge)
        assertEquals(0, c.ui.value.selected)
        assertEquals("죽암휴게소(서울방향)", ready.response.chargers[0].name)
        c.addWaypoint()
        advanceUntilIdle()
        val place = navi.waypoints.single()
        assertEquals(NaviPlace("RT01", "죽암휴게소(서울방향)", LatLng(36.547, 127.44), "충청북도 청주시 서원구 남이면 경부고속도로 302"), place)
        assertEquals(NaviResult.DONE, c.ui.value.navi)
    }

    @Test
    fun anotherStationWithoutAnAddressIsSentWithAnEmptyOne() = runTest {
        val navi = FakeNavi(seoul, cityHall, Trip(8, waypoints))
        val c = route(this, navi) { HttpResult.Ok(res("route-need.json")) }
        c.open()
        advanceUntilIdle()
        c.next()
        c.next()
        assertEquals(2, c.ui.value.selected)
        c.addWaypoint()
        advanceUntilIdle()
        val place = navi.waypoints.single()
        assertEquals("천안삼거리휴게소(서울방향)", place.name)
        assertEquals("", place.address)
        // Wraps around.
        c.next()
        c.next()
        assertEquals(0, c.ui.value.selected)
    }

    @Test
    fun noChargeNeededHasNoActionAndLowBatteryStillRecommends() = runTest {
        val navi = FakeNavi(seoul, cityHall, Trip(52, waypoints))
        val fine = route(this, navi, soc = 80) { HttpResult.Ok(res("route-fine.json")) }
        fine.open()
        advanceUntilIdle()
        val ready = fine.ui.value.state as RouteState.Ready
        assertEquals(false, ready.response.needCharge)
        assertTrue(ready.response.actions.isEmpty())

        val low = route(this, FakeNavi(seoul, cityHall, Trip(0, waypoints)), soc = 6) { HttpResult.Ok(res("route-low.json")) }
        low.open()
        advanceUntilIdle()
        val lowReady = low.ui.value.state as RouteState.Ready
        assertFalse(lowReady.response.chargers[0].reachable!!)
        assertEquals(0, low.ui.value.selected)
    }

    @Test
    fun noneFoundKeepsTheCoverageNote() = runTest {
        val c = route(this, FakeNavi(seoul, cityHall, Trip(8, waypoints))) { HttpResult.Ok(res("route-none.json")) }
        c.open()
        advanceUntilIdle()
        val ready = c.ui.value.state as RouteState.Ready
        assertTrue(ready.response.chargers.isEmpty())
        assertEquals(-1, c.ui.value.selected)
        assertEquals("경로 근처 충전소 1곳 중 지금 비어 있는 50kW 이상 충전기가 없어요.", ready.response.coverageNote)
    }

    @Test
    fun withoutADestinationOrBatteryNothingIsSent() = runTest {
        val sent = mutableListOf<RouteChargersRequest>()
        val noRoute = route(this, FakeNavi(null, cityHall)) { sent += it; HttpResult.Ok("") }
        noRoute.open()
        advanceUntilIdle()
        assertEquals(RouteState.NoRoute, noRoute.ui.value.state)
        val noSoc = route(this, FakeNavi(seoul, cityHall), soc = null) { sent += it; HttpResult.Ok("") }
        noSoc.open()
        advanceUntilIdle()
        assertEquals(RouteState.NoCar, noSoc.ui.value.state)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun withoutATripTheRequestHasNoWaypointsOrArrival() = runTest {
        val sent = mutableListOf<RouteChargersRequest>()
        val c = route(this, FakeNavi(seoul, cityHall, trip = null)) { sent += it; HttpResult.Status(503, "") }
        c.open()
        advanceUntilIdle()
        assertTrue(sent.single().routePoints.isEmpty())
        assertNull(sent.single().arrivalSoc)
        assertEquals(RouteState.Failed(ChargerFailure.COLLECTING), c.ui.value.state)
    }

    @Test
    fun textHelpers() {
        assertEquals("850m", ChargerText.distance(850))
        assertEquals("24.4km", ChargerText.distance(24_352))
        assertEquals("100kW", ChargerText.kw(100.0))
        assertEquals("3시간 전", ChargerText.age(200))
        assertEquals("26.6%", ChargerText.percent(26.6))
        assertEquals("죽암", shortName("죽암휴게소(서울방향)"))
        assertEquals("천안삼거리", shortName("천안삼거리휴게소(서울방향)"))
    }
}
