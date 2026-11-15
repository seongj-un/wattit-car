package app.wattit.car.ui

import app.wattit.car.car.CarReading
import app.wattit.car.car.CarSource
import app.wattit.car.car.ChargingWatcher
import app.wattit.car.car.NaviSource
import app.wattit.car.car.Speaker
import app.wattit.car.data.ChargeTargetRequest
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LeakCheckRequest
import app.wattit.car.data.MemorySetupStore
import app.wattit.car.domain.LeakInput
import app.wattit.car.domain.LeakState
import app.wattit.car.domain.TargetState
import app.wattit.car.domain.TargetText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leak check and charge target with real server answers saved at 2026-11-16 18:00 (Mon). */
@OptIn(ExperimentalCoroutinesApi::class)
class LeakTargetControllerTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private class FakeCar(val reading: CarReading, val efficiency: Double? = 4.8) : CarSource {
        override suspend fun read() = reading
        override suspend fun efficiencyKmPerKwh() = efficiency
        override fun release() = Unit
    }

    private class FakeSpeaker : Speaker {
        val said = mutableListOf<String>()
        override fun speak(text: String) {
            said += text
        }
        override fun release() = Unit
    }

    private class FakeCharging(val works: Boolean) : ChargingWatcher {
        var onCharging: (() -> Unit)? = null
        override suspend fun start(onCharging: () -> Unit): Boolean {
            this.onCharging = onCharging
            return works
        }
        override fun stop() = Unit
    }

    private class FakeNavi(val metres: Int?) : NaviSource {
        override suspend fun remainDistanceM() = metres
        override fun release() = Unit
    }

    private val car32 = CarReading(32, 77400, null)

    private fun leak(
        scope: kotlinx.coroutines.CoroutineScope,
        answer: (LeakCheckRequest) -> HttpResult,
        store: MemorySetupStore = MemorySetupStore(),
        speaker: FakeSpeaker = FakeSpeaker(),
        charging: FakeCharging = FakeCharging(true),
        reading: CarReading = car32,
    ) = LeakController(scope, FakeCar(reading), { answer(it) }, speaker, charging, store::load, store::save)

    @Test
    fun manualHomeCheckSendsCarValuesAndSpeaksTheLeak() = runTest {
        val sent = mutableListOf<LeakCheckRequest>()
        val speaker = FakeSpeaker()
        val c = leak(this, { sent += it; HttpResult.Ok(res("leak-home.json")) }, speaker = speaker)
        c.askNow()
        assertEquals(LeakState.Asking(LeakInput("home")), c.state.value)
        c.check(LeakInput("home"))
        advanceUntilIdle()
        val result = c.state.value as LeakState.Result
        assertEquals(1995, result.response.leakWon)
        assertEquals("22:00", result.response.reservation!!.startHhmm)
        assertEquals(LeakCheckRequest("home", 32, 77400, 80, chargerKw = 7.0, mode = "self_low"), sent.single())
        assertEquals(1, speaker.said.size)
    }

    @Test
    fun publicCheckNeedsPaymentAndSpeedAndRemembersThem() = runTest {
        val store = MemorySetupStore()
        val sent = mutableListOf<LeakCheckRequest>()
        val c = leak(this, { sent += it; HttpResult.Ok(res("leak-public.json")) }, store = store)
        c.check(LeakInput("public", "nonmember", null))
        assertTrue(c.state.value is LeakState.Asking)
        assertTrue(sent.isEmpty())
        c.check(LeakInput("public", "nonmember", "fast"))
        advanceUntilIdle()
        assertEquals(LeakCheckRequest("public", 32, 77400, 80, payment = "nonmember", chargerSpeed = "fast"), sent.single())
        assertEquals(ChargingSetup(place = "public", payment = "nonmember", chargerSpeed = "fast"), store.load())
        val result = c.state.value as LeakState.Result
        assertEquals("payment", result.response.cause)
        assertEquals(466.5, result.response.unitPriceNow!!, 0.0)
        // Next time the driver is asked with the last answers filled in.
        c.close()
        c.askNow()
        assertEquals(LeakState.Asking(LeakInput("public", "nonmember", "fast")), c.state.value)
    }

    @Test
    fun automaticCheckShowsOnlyALeak() = runTest {
        val charging = FakeCharging(true)
        val answers = ArrayDeque(listOf(HttpResult.Ok(res("leak-home-ok.json")), HttpResult.Ok(res("leak-home.json"))))
        val speaker = FakeSpeaker()
        val c = leak(this, { answers.removeFirst() }, charging = charging, speaker = speaker)
        c.watch()
        advanceUntilIdle()
        assertTrue(c.watching.value)
        charging.onCharging!!()
        advanceUntilIdle()
        assertEquals(LeakState.Hidden, c.state.value)
        assertTrue(speaker.said.isEmpty())
        charging.onCharging!!()
        advanceUntilIdle()
        assertTrue(c.state.value is LeakState.Result)
    }

    @Test
    fun automaticCheckAtAPublicChargerAsksFirst() = runTest {
        val charging = FakeCharging(true)
        val sent = mutableListOf<LeakCheckRequest>()
        val store = MemorySetupStore(ChargingSetup(place = "public", payment = "roaming", chargerSpeed = "slow"))
        val c = leak(this, { sent += it; HttpResult.Ok(res("leak-public.json")) }, store = store, charging = charging)
        c.watch()
        advanceUntilIdle()
        charging.onCharging!!()
        advanceUntilIdle()
        assertEquals(LeakState.Asking(LeakInput("public", "roaming", "slow")), c.state.value)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun manualNotLeakingIsShownAndAFullBatteryIsNotSent() = runTest {
        val sent = mutableListOf<LeakCheckRequest>()
        val c = leak(this, { sent += it; HttpResult.Ok(res("leak-home-ok.json")) })
        c.askNow()
        c.check(LeakInput("home"))
        advanceUntilIdle()
        val result = c.state.value as LeakState.Result
        assertFalse(result.response.leaking)
        assertEquals("지금 충전해도 괜찮아요.", result.response.speech)

        val full = leak(this, { sent += it; HttpResult.Ok("") }, reading = CarReading(100, 77400, null))
        full.askNow()
        full.check(LeakInput("home"))
        advanceUntilIdle()
        assertEquals(LeakState.Full, full.state.value)
        assertEquals(1, sent.size)
    }

    @Test
    fun manualFailureOffersRetryButAutomaticStaysQuiet() = runTest {
        val answers = ArrayDeque<HttpResult>(listOf(HttpResult.Failed(java.io.IOException()), HttpResult.Ok(res("leak-home.json"))))
        val c = leak(this, { answers.removeFirst() })
        c.askNow()
        c.check(LeakInput("home"))
        advanceUntilIdle()
        assertEquals(LeakState.Failed(LeakInput("home"), offline = true), c.state.value)
        c.retry()
        advanceUntilIdle()
        assertTrue(c.state.value is LeakState.Result)

        val charging = FakeCharging(true)
        val quiet = leak(this, { HttpResult.Status(500, "") }, charging = charging)
        quiet.watch()
        advanceUntilIdle()
        charging.onCharging!!()
        advanceUntilIdle()
        assertEquals(LeakState.Hidden, quiet.state.value)
    }

    @Test
    fun withoutTheChargingStateTheButtonStays() = runTest {
        val c = leak(this, { HttpResult.Ok("") }, charging = FakeCharging(false))
        c.watch()
        advanceUntilIdle()
        assertFalse(c.watching.value)
    }

    private fun target(
        scope: kotlinx.coroutines.CoroutineScope,
        answer: (ChargeTargetRequest) -> HttpResult,
        navi: Int? = 260_000,
        parked: Boolean? = true,
        efficiency: Double? = 4.8,
    ) = TargetController(scope, FakeCar(car32, efficiency), FakeNavi(navi), { parked }, { answer(it) }, { ChargingSetup() })

    @Test
    fun targetUsesTheNavigationDistanceAndEfficiency() = runTest {
        val sent = mutableListOf<ChargeTargetRequest>()
        val c = target(this, { sent += it; HttpResult.Ok(res("target-260.json")) })
        c.open()
        advanceUntilIdle()
        assertEquals(ChargeTargetRequest(77400, 4.8, 260.0, 32), sent.single())
        val ready = c.state.value as TargetState.Ready
        assertTrue(ready.tripFromNavi)
        assertEquals(90, ready.response.socTarget)
        assertEquals("260km", TargetText.km(ready.tripKm!!))
        assertEquals("70.0%", TargetText.needed(ready))
        assertEquals("260km를 가시려면 ", TargetText.headline(ready).before)
    }

    @Test
    fun noRouteSendsNoDistanceAndThePickedOneIsSentNext() = runTest {
        val sent = mutableListOf<ChargeTargetRequest>()
        val c = target(this, { sent += it; HttpResult.Ok(res(if (it.nextTripKm == null) "target-unknown.json" else "target-600.json")) }, navi = null)
        c.open()
        advanceUntilIdle()
        assertNull(sent.last().nextTripKm)
        val unknown = c.state.value as TargetState.Ready
        assertEquals("unknown", unknown.response.reason)
        assertEquals("다음 이동 거리를 몰라 평소 목표로 정했어요", TargetText.subLine(unknown))
        c.pickDistance(500.0)
        advanceUntilIdle()
        assertEquals(500.0, sent.last().nextTripKm!!, 0.0)
        val far = c.state.value as TargetState.Ready
        assertFalse(far.tripFromNavi)
        assertTrue(far.response.needsChargeOnRoute)
    }

    @Test
    fun socIsSentOnlyInPark() = runTest {
        val sent = mutableListOf<ChargeTargetRequest>()
        target(this, { sent += it; HttpResult.Ok(res("target-260.json")) }, parked = false).open()
        target(this, { sent += it; HttpResult.Ok(res("target-260.json")) }, parked = null).open()
        advanceUntilIdle()
        assertEquals(listOf(null, null), sent.map { it.socNow })
    }

    @Test
    fun metresBecomeKilometresWithOneDecimal() = runTest {
        val sent = mutableListOf<ChargeTargetRequest>()
        target(this, { sent += it; HttpResult.Ok(res("target-260.json")) }, navi = 128_849).open()
        advanceUntilIdle()
        assertEquals(128.8, sent.single().nextTripKm!!, 0.0)
    }
}
