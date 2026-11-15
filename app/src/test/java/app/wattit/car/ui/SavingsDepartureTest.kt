package app.wattit.car.ui

import app.wattit.car.car.CarReading
import app.wattit.car.car.CarSource
import app.wattit.car.car.GearWatcher
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.HttpResult
import app.wattit.car.data.MemoryDriveLogStore
import app.wattit.car.data.MemorySetupStore
import app.wattit.car.domain.KST
import app.wattit.car.domain.RetryBackoff
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime

/**
 * Savings report, departures and settings with answers from the server's own code (ev-charge-time main) on a
 * scratch database with test rows, at 2026-11-16 18:00 (Mon).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SavingsDepartureTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private val now = ZonedDateTime.of(2026, 11, 16, 18, 0, 0, 0, KST)

    /** A token store that answers with "t1", or "t2" after a 401. */
    private class Tokens(var token: String? = "t1") {
        val issued = mutableListOf<String>()
        suspend fun authed(call: suspend (String) -> HttpResult): HttpResult? {
            val first = token ?: return null
            val result = call(first)
            if (result is HttpResult.Status && result.code == 401) {
                token = "t2"
                issued += "t2"
                return call("t2")
            }
            return result
        }
    }

    private class FakeCar(var soc: Int?) : CarSource {
        override suspend fun read() = CarReading(soc, 77400, "아이오닉 5")
        override suspend fun efficiencyKmPerKwh() = 4.8
        override fun release() = Unit
    }

    private class FakeGear : GearWatcher {
        var onGear: ((Boolean) -> Unit)? = null
        override suspend fun start(onGear: (parked: Boolean) -> Unit): Boolean {
            this.onGear = onGear
            return true
        }
        override fun stop() = Unit
    }

    @Test
    fun aMonthAndEachEarlierMonthOfTheYearAreAsked() = runTest {
        val asked = mutableListOf<String>()
        val tokens = Tokens()
        val c = SavingsController(this, tokens::authed, { month, _ -> asked += month; HttpResult.Ok(res("savings-$month.json")) }, { now })
        c.open()
        advanceUntilIdle()
        val ready = c.state.value as SavingsState.Ready
        assertEquals(YearMonth.of(2026, 11), ready.month)
        assertEquals(7895, ready.summary.monthWon)
        assertEquals(50495, ready.summary.yearWon)
        assertEquals(5, ready.summary.monthCount)
        assertEquals(44995, ready.summary.byCause.timeWon)
        assertEquals((1..11).map { "2026-%02d".format(it) }.toSet(), asked.toSet())
        assertEquals("2026-11", asked.first())
        assertEquals(listOf(0, 0, 0, 0, 0, 2600, 9700, 12400, 7600, 10300, 7895), (1..11).map { ready.monthsWon[it] })
        // Twelve months are not asked for the current year.
        assertNull(ready.monthsWon[12])
        // Going back uses the answers already read.
        c.previous()
        advanceUntilIdle()
        assertEquals(10300, (c.state.value as SavingsState.Ready).summary.monthWon)
        assertEquals(11, asked.size)
        // No month after the current one.
        c.show(YearMonth.of(2026, 12))
        advanceUntilIdle()
        assertEquals(YearMonth.of(2026, 10), (c.state.value as SavingsState.Ready).month)
    }

    @Test
    fun aMonthWithoutSavingsAndAFreshDeviceUseTheServersSentence() = runTest {
        val c = SavingsController(this, Tokens()::authed, { _, _ -> HttpResult.Ok(res("savings-empty.json")) }, { now })
        c.open()
        advanceUntilIdle()
        val ready = c.state.value as SavingsState.Ready
        assertEquals(0, ready.summary.totalWon)
        assertEquals("아직 아낀 기록이 없어요. 와트잇 추천대로 충전하면 여기에 쌓여요.", ready.summary.speech)
    }

    @Test
    fun savingsFailuresAreNamed() = runTest {
        val none = SavingsController(this, Tokens(null)::authed, { _, _ -> HttpResult.Ok("") }, { now })
        none.open()
        advanceUntilIdle()
        assertEquals(SavingsState.Failed(YearMonth.of(2026, 11), TokenFailure.NO_TOKEN), none.state.value)
        val offline = SavingsController(this, Tokens()::authed, { _, _ -> HttpResult.Failed(java.io.IOException()) }, { now })
        offline.open()
        advanceUntilIdle()
        assertEquals(SavingsState.Failed(YearMonth.of(2026, 11), TokenFailure.OFFLINE), offline.state.value)
        // A 401 gets one new token and the call again.
        val tokens = Tokens()
        val renewed = SavingsController(this, tokens::authed, { month, token -> if (token == "t1") HttpResult.Status(401, "") else HttpResult.Ok(res("savings-$month.json")) }, { now })
        renewed.open()
        advanceUntilIdle()
        assertTrue(renewed.state.value is SavingsState.Ready)
        assertEquals(listOf("t2"), tokens.issued)
    }

    @Test
    fun theSuggestionIsForTomorrowAndUsedAsTheDeparture() = runTest {
        val asked = mutableListOf<String>()
        val c = DepartureController(this, Tokens()::authed, { date, _ -> asked += date; HttpResult.Ok(res("suggest-high.json")) }, { now })
        c.open()
        advanceUntilIdle()
        assertEquals(listOf("2026-11-17"), asked)
        val ready = c.state.value as DepartureState.Ready
        assertEquals("high", ready.suggestion.confidence)
        assertEquals(7, ready.suggestion.basisCount)
        assertEquals(LocalTime.of(7, 30), ready.picked)
        c.step(-10)
        c.step(-10)
        c.step(-10)
        c.step(-10)
        assertEquals(LocalTime.of(6, 50), (c.state.value as DepartureState.Ready).picked)
        assertEquals(ZonedDateTime.parse("2026-11-17T06:50:00+09:00[Asia/Seoul]"), c.departure(LocalTime.of(6, 50)))
    }

    @Test
    fun withoutASuggestionThePickerStartsAtThePlansDefault() = runTest {
        val c = DepartureController(this, Tokens()::authed, { _, _ -> HttpResult.Ok(res("suggest-none.json")) }, { now })
        c.open()
        advanceUntilIdle()
        val ready = c.state.value as DepartureState.Ready
        assertNull(ready.suggested)
        assertEquals(LocalTime.of(8, 0), ready.picked)
        assertEquals("내일 몇 시에 출발하세요?", ready.suggestion.speech)
        val low = DepartureController(this, Tokens()::authed, { _, _ -> HttpResult.Ok(res("suggest-low.json")) }, { now })
        low.open()
        advanceUntilIdle()
        assertEquals(LocalTime.of(7, 50), (low.state.value as DepartureState.Ready).picked)
    }

    private fun driveLog(
        scope: kotlinx.coroutines.CoroutineScope,
        store: MemoryDriveLogStore,
        car: FakeCar,
        gear: FakeGear,
        departures: MutableList<String> = mutableListOf(),
        confirms: MutableList<String> = mutableListOf(),
        clock: () -> ZonedDateTime = { now },
        departureAnswer: () -> HttpResult = { HttpResult.Ok(res("departure-created.json")) },
        confirmAnswer: () -> HttpResult = { HttpResult.Ok("{}") },
    ) = DriveLog(
        scope, gear, car, store, Tokens()::authed,
        { at, _ -> departures += at; departureAnswer() },
        { id, _ -> confirms += id; confirmAnswer() },
        clock,
        RetryBackoff { it },
    )

    @Test
    fun onlyTheDaysFirstReleaseFromParkIsSent() = runTest {
        val store = MemoryDriveLogStore()
        val gear = FakeGear()
        val sent = mutableListOf<String>()
        var clock = ZonedDateTime.of(2026, 11, 16, 7, 31, 0, 0, KST)
        val log = driveLog(this, store, FakeCar(60), gear, sent, clock = { clock })
        log.start()
        advanceUntilIdle()
        // Started while driving: no departure.
        gear.onGear!!(false)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        gear.onGear!!(true)
        gear.onGear!!(false)
        advanceUntilIdle()
        assertEquals(listOf("2026-11-16T07:31:00+09:00"), sent)
        // A second release the same day (the office, a shop) is not sent.
        clock = clock.withHour(12)
        gear.onGear!!(true)
        gear.onGear!!(false)
        advanceUntilIdle()
        assertEquals(1, sent.size)
        // The next day counts again.
        clock = clock.plusDays(1).withHour(7)
        gear.onGear!!(true)
        gear.onGear!!(false)
        advanceUntilIdle()
        assertEquals(2, sent.size)
        assertTrue(store.pendingDepartures.isEmpty())
    }

    @Test
    fun anUnsentDepartureWaitsAndGoesOutLater() = runTest {
        val store = MemoryDriveLogStore()
        val gear = FakeGear()
        val sent = mutableListOf<String>()
        var answer: HttpResult = HttpResult.Failed(java.io.IOException())
        val log = driveLog(this, store, FakeCar(60), gear, sent, departureAnswer = { answer })
        log.start()
        advanceUntilIdle()
        gear.onGear!!(true)
        gear.onGear!!(false)
        advanceTimeBy(1_000)
        assertEquals(listOf("2026-11-16T18:00:00+09:00"), store.pendingDepartures)
        answer = HttpResult.Status(429, "", retryAfterSeconds = 60)
        advanceTimeBy(RetryBackoff.FIRST_MS + 1)
        assertEquals(1, store.pendingDepartures.size)
        answer = HttpResult.Ok(res("departure-merged.json"))
        advanceTimeBy(61_000)
        assertTrue(store.pendingDepartures.isEmpty())
        assertEquals(3, sent.size)
        log.stop()
    }

    @Test
    fun aRejectedOrOldDepartureIsDropped() = runTest {
        val store = MemoryDriveLogStore().apply {
            pendingDepartures = listOf("2026-08-01T07:30:00+09:00", "2026-11-14T07:40:00+09:00", "2026-11-15T07:35:00+09:00")
        }
        val sent = mutableListOf<String>()
        val answers = ArrayDeque<HttpResult>(listOf(HttpResult.Status(422, ""), HttpResult.Ok("{}")))
        val log = driveLog(this, store, FakeCar(60), FakeGear(), sent, departureAnswer = { answers.removeFirst() })
        log.start()
        advanceUntilIdle()
        // Older than 90 days: never sent.
        assertEquals(listOf("2026-11-14T07:40:00+09:00", "2026-11-15T07:35:00+09:00"), sent)
        assertTrue(store.pendingDepartures.isEmpty())
    }

    @Test
    fun theHeardSavingIsConfirmedOnlyWhenTheBatteryRose() = runTest {
        val store = MemoryDriveLogStore()
        val gear = FakeGear()
        val car = FakeCar(40)
        val confirms = mutableListOf<String>()
        val id = "3f2b8c1e-5d6a-4f7b-9c8d-0e1f2a3b4c5d"
        val first = driveLog(this, store, car, gear, confirms = confirms)
        first.start()
        advanceUntilIdle()
        first.offer(id)
        gear.onGear!!(false)
        gear.onGear!!(true)
        advanceUntilIdle()
        assertEquals(40, store.parkedSoc)
        // Next start, not charged: nothing confirmed, the saving stays.
        driveLog(this, store, FakeCar(40), FakeGear(), confirms = confirms).start()
        advanceUntilIdle()
        assertTrue(confirms.isEmpty())
        assertEquals(id, store.pendingSavingId)
        // Charged overnight: confirmed once and forgotten.
        driveLog(this, store, FakeCar(80), FakeGear(), confirms = confirms).start()
        advanceUntilIdle()
        assertEquals(listOf(id), confirms)
        assertNull(store.pendingSavingId)
        assertNull(store.parkedSoc)
    }

    @Test
    fun anExpiredSavingIsDroppedAndAServerErrorKeepsIt() = runTest {
        val id = "3f2b8c1e-5d6a-4f7b-9c8d-0e1f2a3b4c5d"
        val expired = MemoryDriveLogStore().apply { pendingSavingId = id; parkedSoc = 30 }
        driveLog(this, expired, FakeCar(80), FakeGear(), confirmAnswer = { HttpResult.Status(410, "") }).start()
        advanceUntilIdle()
        assertNull(expired.pendingSavingId)
        val busy = MemoryDriveLogStore().apply { pendingSavingId = id; parkedSoc = 30 }
        val log = driveLog(this, busy, FakeCar(80), FakeGear(), confirmAnswer = { HttpResult.Status(503, "") })
        log.start()
        advanceTimeBy(1_000)
        assertEquals(id, busy.pendingSavingId)
        log.stop()
    }

    @Test
    fun settingsReplanAndErase() = runTest {
        val setup = MemorySetupStore()
        val log = MemoryDriveLogStore().apply { pendingDepartures = listOf("2026-11-16T07:31:00+09:00"); pendingSavingId = "x" }
        var replans = 0
        var resets = 0
        val deletes = mutableListOf<String>()
        val c = SettingsController(
            this, FakeCar(40), setup, log, { replans++ }, Tokens()::authed,
            { token -> deletes += token; HttpResult.Ok(res("departures-deleted.json")) }, { resets++ },
        )
        c.open(listOf(PermissionLine("위치(주변 충전소)", false)))
        advanceUntilIdle()
        assertEquals("아이오닉 5", c.ui.value.model)
        assertEquals(77400, c.ui.value.capacityWh)
        c.update(ChargingSetup(chargerKw = 11.0, mode = "self_high", socTarget = 90))
        c.update(ChargingSetup(chargerKw = 11.0, mode = "self_high", socTarget = 90))
        assertEquals(1, replans)
        assertEquals(ChargingSetup(chargerKw = 11.0, mode = "self_high", socTarget = 90), setup.load())
        c.ask(Erase.DEPARTURES)
        assertEquals(Erase.DEPARTURES, c.ui.value.confirming)
        c.confirm()
        advanceUntilIdle()
        assertEquals("출발 기록 1건을 지웠어요.", c.ui.value.message)
        assertTrue(log.pendingDepartures.isEmpty())
        c.ask(Erase.SAVINGS)
        c.confirm()
        advanceUntilIdle()
        assertEquals(1, resets)
        assertNull(log.pendingSavingId)
        assertEquals(2, deletes.size)
        // Cancel does nothing.
        c.ask(Erase.SAVINGS)
        c.cancel()
        advanceUntilIdle()
        assertEquals(1, resets)
    }

    @Test
    fun chartTopIsARoundAmount() {
        assertEquals(20000, niceCeiling(12400))
        assertEquals(10000, niceCeiling(10000))
        assertEquals(5000, niceCeiling(4100))
        assertEquals(0, niceCeiling(0))
    }
}
