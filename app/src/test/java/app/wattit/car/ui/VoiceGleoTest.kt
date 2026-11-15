package app.wattit.car.ui

import app.wattit.car.car.Destination
import app.wattit.car.car.Heard
import app.wattit.car.car.Listener
import app.wattit.car.car.NaviPlace
import app.wattit.car.car.NaviResult
import app.wattit.car.car.NaviSource
import app.wattit.car.car.ReadingProgress
import app.wattit.car.car.Speaker
import app.wattit.car.data.ApiJson
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LatLng
import app.wattit.car.data.VoiceContext
import app.wattit.car.data.VoiceRequest
import app.wattit.car.data.VoiceTurn
import app.wattit.car.domain.Gleo
import app.wattit.car.domain.GleoFunction
import app.wattit.car.domain.PlanState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * Voice (screen 10) with answers from the server's own code (ev-charge-time main) and a scripted stand-in
 * for Claude, and the Gleo schema, intents and callbacks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceGleoTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private class Ears(vararg heard: Heard) : Listener {
        val queue = ArrayDeque(heard.toList())
        var turns = 0
        override suspend fun listen(onPartial: (String) -> Unit): Heard {
            turns++
            val next = queue.removeFirstOrNull() ?: Heard.Silence
            if (next is Heard.Text) onPartial(next.value)
            return next
        }
    }

    private class Mouth : Speaker {
        val said = mutableListOf<String>()
        override fun speak(text: String) {
            said += text
        }
        override fun speakSentences(sentences: List<String>, onProgress: (ReadingProgress) -> Unit) {
            said += sentences.joinToString(" ")
            onProgress(ReadingProgress.Done)
        }
        override fun release() = Unit
    }

    private class Navi(val answer: NaviResult = NaviResult.DONE) : NaviSource {
        val guided = mutableListOf<NaviPlace>()
        val waypoints = mutableListOf<NaviPlace>()
        override suspend fun navigate(place: NaviPlace): NaviResult {
            guided += place
            return answer
        }
        override suspend fun addWaypoint(place: NaviPlace): NaviResult {
            waypoints += place
            return answer
        }
        override suspend fun destination(): Destination? = null
    }

    private val car = VoiceContext(socNow = 32, batteryCapacityWh = 77400, lat = 36.3504, lng = 127.3845, chargerKw = 7.0, place = "home")

    private suspend fun authed(call: suspend (String) -> HttpResult): HttpResult? = call("t1")

    private fun voice(
        scope: kotlinx.coroutines.CoroutineScope,
        ears: Ears,
        mouth: Mouth,
        navi: Navi = Navi(),
        sent: MutableList<VoiceRequest> = mutableListOf(),
        saved: MutableList<String?> = mutableListOf(),
        answer: (VoiceRequest) -> HttpResult,
    ) = VoiceController(scope, ears, mouth, ::authed, { r, _ -> sent += r; answer(r) }, { car }, navi, { saved += it })

    @Test
    fun aQuestionGetsTheServersAnswerAndReservation() = runTest {
        val sent = mutableListOf<VoiceRequest>()
        val saved = mutableListOf<String?>()
        val mouth = Mouth()
        val c = voice(this, Ears(Heard.Text("집에 가서 언제 충전하면 돼?")), mouth, sent = sent, saved = saved) { HttpResult.Ok(res("voice-plan.json")) }
        c.open()
        advanceUntilIdle()
        assertEquals(VoiceRequest(text = "집에 가서 언제 충전하면 돼?", context = car), sent.single())
        val ui = c.ui.value
        assertEquals(VoicePhase.IDLE, ui.phase)
        assertEquals("22:00", ui.reservation!!.startHhmm)
        assertEquals("03:19", ui.reservation!!.endHhmm)
        assertTrue(ui.answer!!.contains("1,995원"))
        assertEquals(listOf(ui.answer), mouth.said)
        assertEquals(listOf("4bcd95e3-5400-4111-9557-8dc919eb1bd0"), saved)
    }

    @Test
    fun theArrivalQuestionOpensTheMicrophoneAndTheAnswerCarriesHistory() = runTest {
        val sent = mutableListOf<VoiceRequest>()
        val ears = Ears(Heard.Text("응"))
        val answers = ArrayDeque(listOf(HttpResult.Ok(res("voice-arrival.json")), HttpResult.Ok(res("voice-plan.json"))))
        val c = voice(this, ears, Mouth(), sent = sent) { answers.removeFirst() }
        c.open(trigger = "arrival_briefing")
        advanceUntilIdle()
        assertEquals("arrival_briefing", sent[0].trigger)
        assertNull(sent[0].text)
        // ask → the microphone opens right after the question, without a button.
        assertEquals(1, ears.turns)
        assertEquals(
            listOf(VoiceTurn("wattit", "집에 도착하면 배터리가 30% 남아요. 내일 몇 시에 출발하세요?")),
            sent[1].history,
        )
        assertEquals("응", sent[1].text)
    }

    @Test
    fun aYesToTheWaypointGoesToTheNavigationNotTheServer() = runTest {
        val sent = mutableListOf<VoiceRequest>()
        val navi = Navi()
        val ears = Ears(Heard.Text("가는 길에 충전할 데 있어?"), Heard.Text("응, 넣어 줘"))
        val c = voice(this, ears, Mouth(), navi, sent) { HttpResult.Ok(res("voice-route.json")) }
        c.open()
        advanceUntilIdle()
        assertEquals(1, sent.size)
        assertEquals(2, ears.turns)
        val place = navi.waypoints.single()
        assertEquals(NaviPlace("DJ01", "둔산동 공영주차장", LatLng(36.3518, 127.379), "대전광역시 서구 둔산동 1420"), place)
        assertEquals(NaviResult.DONE, c.ui.value.navi)
        assertNull(c.ui.value.place)
        assertEquals("경유지로 넣었어요.", c.ui.value.answer)
    }

    @Test
    fun theNavigateButtonAndAFailedNavigation() = runTest {
        val navi = Navi(NaviResult.FAILED)
        val c = voice(this, Ears(Heard.Text("근처 빈 급속충전기 있어?")), Mouth(), navi) { HttpResult.Ok(res("voice-chargers.json")) }
        c.open()
        advanceUntilIdle()
        assertEquals("navigate", c.ui.value.place!!.type)
        // No question at the end of this answer: the microphone stays closed.
        c.accept()
        advanceUntilIdle()
        assertEquals("DJ01", navi.guided.single().id)
        assertEquals(NaviResult.FAILED, c.ui.value.navi)
        assertEquals("내비에 넣지 못했어요. 내비에서 직접 검색해 주세요.", c.ui.value.answer)
    }

    @Test
    fun anotherAnswerThanYesIsANewQuestion() {
        assertTrue(VoiceText.agrees("응"))
        assertTrue(VoiceText.agrees("네, 맞아요."))
        assertTrue(VoiceText.agrees("응 넣어줘"))
        assertFalse(VoiceText.agrees("어"))
        assertFalse(VoiceText.agrees("그럼"))
        assertFalse(VoiceText.agrees("응 근데 다른 데"))
    }

    @Test
    fun theDailyLimitAndAMissingKeyReadTheServersSentence() = runTest {
        val mouth = Mouth()
        val limited = voice(this, Ears(Heard.Text("충전 계획 알려 줘")), mouth) {
            HttpResult.Status(429, res("voice-429.json"), retryAfterSeconds = 21600)
        }
        limited.open()
        advanceUntilIdle()
        assertEquals("오늘은 음성 대화를 많이 쓰셔서 여기까지예요. 내일 다시 말씀해 주세요.", limited.ui.value.answer)
        assertTrue(limited.available.value)
        val off = voice(this, Ears(Heard.Text("충전 계획 알려 줘")), mouth) { HttpResult.Status(501, res("voice-501.json")) }
        off.open()
        advanceUntilIdle()
        assertEquals("음성 대화는 아직 준비 중이에요.", off.ui.value.answer)
        assertFalse(off.available.value)
        assertEquals(2, mouth.said.size)
    }

    @Test
    fun silenceAndOfflineAreShownNotSpoken() = runTest {
        val mouth = Mouth()
        val quiet = voice(this, Ears(Heard.Silence), mouth) { HttpResult.Ok("") }
        quiet.open()
        advanceUntilIdle()
        assertEquals("말씀을 듣지 못했어요. \"다시 말하기\"를 눌러 주세요.", quiet.ui.value.notice)
        val offline = voice(this, Ears(Heard.Text("충전 계획")), mouth) { HttpResult.Failed(java.io.IOException()) }
        offline.open()
        advanceUntilIdle()
        assertEquals("서버에 닿지 않아요. 인터넷 연결을 확인해 주세요.", offline.ui.value.notice)
        assertTrue(mouth.said.isEmpty())
        offline.close()
        assertEquals(VoicePhase.HIDDEN, offline.ui.value.phase)
    }

    @Test
    fun historyKeepsTheLastSixTurns() {
        val turns = (1..8).map { VoiceTurn(if (it % 2 == 1) "driver" else "wattit", "말 $it") }
        assertEquals((3..8).map { "말 $it" }, VoiceText.trimmed(turns).map { it.text })
    }

    @Test
    fun theSchemaHasThreeActivityFunctionsInCapitals() {
        val file = java.io.File("src/main/assets/schema.json").takeIf { it.exists() } ?: java.io.File("app/src/main/assets/schema.json")
        val schema = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals("app.wattit.car", schema["packageName"]!!.jsonPrimitive.content)
        val functions = schema["actionCalls"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject }
        assertEquals(GleoFunction.entries.map { it.name }, functions.map { it["name"]!!.jsonPrimitive.content })
        functions.forEach { f ->
            assertEquals("activity", f["component"]!!.jsonPrimitive.content)
            assertTrue(Regex("^[A-Z]+(_[A-Z]+)*$").matches(f["name"]!!.jsonPrimitive.content))
            assertEquals("object", f["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun gleoParametersArriveInEveryShapeTheGuideShows() {
        val plain = Gleo.parse("CHECK_MONEY_LEAK", """{"place":"public","payment":"nonmember"}""")!!
        assertEquals(mapOf("place" to "public", "payment" to "nonmember"), plain.params)
        val quoted = Gleo.parse("GET_CHARGE_PLAN", "\"{\\\"departTime\\\":\\\"07:30\\\"}\"")!!
        assertEquals(LocalTime.of(7, 30), Gleo.departTime(quoted))
        val wrapped = Gleo.parse("FIND_EMPTY_CHARGER", """{"actionParameters":{"fastOnly":false}}""")!!
        assertEquals("false", wrapped.params["fastOnly"])
        val extras = Gleo.parse("CHECK_MONEY_LEAK", null, mapOf("place" to "home"))!!
        assertEquals("home", extras.params["place"])
        assertNull(Gleo.parse("android.intent.action.MAIN", null))
        assertEquals(emptyMap<String, String>(), Gleo.parse("GET_CHARGE_PLAN", "not json")!!.params)
    }

    @Test
    fun gleoCallbacksAreEnglishWithTheServersNumbers() {
        val plan = PlanState.Ready(32, 80, ApiJson.parsePlan(res("plan-mon-90.json")))
        val reply = Gleo.planReply(plan)
        assertEquals("success", reply.status)
        val r = plan.response.reservation!!
        assertTrue(reply.message.startsWith("Set the car's charging reservation from ${r.startHhmm} to ${r.endHhmm}"))
        assertTrue(reply.message.all { it.code < 128 })
        val json = Json.parseToJsonElement(reply.json()).jsonObject
        assertEquals("GET_CHARGE_PLAN", json["functionName"]!!.jsonPrimitive.content)
        assertEquals("fail", Gleo.planReply(PlanState.Offline).status)
        assertEquals("success", Gleo.planReply(PlanState.NotNeeded(85, 80)).status)

        val stations = ApiJson.parseStations(res("chargers-fast.json"))
        val chargers = Gleo.chargersReply(stations, fastOnly = true)
        assertTrue(chargers.message.startsWith("Nearest free fast charger: ${stations[0].name}, ${stations[0].distanceM} m away,"))
        assertEquals("fail", Gleo.chargersReply(null, true).status)
        assertEquals("No free fast charger was found within 10 km.", Gleo.chargersReply(emptyList(), true).message)

        val leak = ApiJson.parseLeakCheck(res("leak-home.json"))
        assertEquals("Charging now costs about 1995 won more than charging from 22:00.", Gleo.leakReply(leak, false).message)
        assertEquals("Charging now is fine; no money is leaking.", Gleo.leakReply(ApiJson.parseLeakCheck(res("leak-home-ok.json")), false).message)
        assertEquals("fail", Gleo.leakReply(null, failed = false).status)
    }
}
