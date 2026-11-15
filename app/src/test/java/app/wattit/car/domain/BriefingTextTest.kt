package app.wattit.car.domain

import app.wattit.car.data.HttpResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Real server answers saved from the backend at fixed times (2026-11-16 Mon 18:00, 08:10, 11-17 02:30). */
class BriefingTextTest {

    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val monday = LocalDate.of(2026, 11, 16)

    private fun ready(name: String, today: LocalDate = monday) = BriefingText.parse(HttpResult.Ok(res(name)), today)!!

    @Test
    fun eveningBriefingNeedsCharging() {
        val r = ready("briefing-mon-1800.json")
        assertEquals(
            listOf(
                "지금은 요금이 비싼 시간이고, 저녁 7시부터 싸져요.",
                "배터리가 32%라 오늘 밤 충전하세요.",
                "내일 오전 8시 출발 기준으로 밤 10시부터 새벽 3시 19분까지 예약하면 약 1,995원 아껴요.",
            ),
            r.sentences,
        )
        assertEquals(Headline("배터리가 32%라 ", "오늘 밤", " 충전하세요."), BriefingText.headline(r.response))
        assertEquals("22:00–03:19", BriefingText.bigValue(r.response))
        assertEquals("내일 오전 8시 출발 기준 예약", BriefingText.subLine(r.response, monday))
        assertEquals("₩260.9" to "19:00부터 ₩190.4", BriefingText.priceNow(r.response))
        assertEquals(1995, BriefingText.savingsWon(r.response))
        assertEquals("2026-11-17T08:00+09:00", BriefingText.departAt(r.response).toString())
    }

    @Test
    fun enoughBatteryHasNoReservationOrSaving() {
        val r = ready("briefing-enough.json")
        assertEquals(2, r.sentences.size)
        assertEquals(Headline("배터리가 72%라 ", "오늘 밤은", " 충전 안 해도 돼요."), BriefingText.headline(r.response))
        assertEquals("72%", BriefingText.bigValue(r.response))
        assertEquals("지금 배터리", BriefingText.subLine(r.response, monday))
        assertEquals("₩190.4" to "22:00부터 ₩136.8", BriefingText.priceNow(r.response))
        assertNull(BriefingText.savingsWon(r.response))
    }

    @Test
    fun tooLateForAReservationShowsTheBatteryAndNoNextPrice() {
        val r = ready("briefing-late.json", LocalDate.of(2026, 11, 17))
        assertEquals("배터리가 20%라 오늘 밤 충전하세요.", r.sentences[1])
        assertEquals("20%", BriefingText.bigValue(r.response))
        assertEquals("₩136.8" to null, BriefingText.priceNow(r.response))
        assertNull(BriefingText.savingsWon(r.response))
    }

    @Test
    fun usualDepartureIsNamed() {
        val body = res("briefing-mon-1800.json")
            .replace("\"depart_basis\": \"default\"", "\"depart_basis\": \"usual\"")
            .replace("2026-11-17T08:00:00+09:00", "2026-11-17T07:30:00+09:00")
        val r = BriefingText.parse(HttpResult.Ok(body), monday)!!
        assertEquals("평소처럼 내일 오전 7시 30분 출발 기준 예약", BriefingText.subLine(r.response, monday))
    }

    @Test
    fun sentencesSplitOnlyAfterSentenceMarks() {
        assertEquals(listOf("가.", "나?", "다!"), BriefingText.sentences(" 가. 나?  다! "))
        assertEquals(listOf("1,995원 아껴요."), BriefingText.sentences("1,995원 아껴요."))
    }

    @Test
    fun brokenAnswersGiveNothing() {
        assertNull(BriefingText.parse(HttpResult.Ok("{}"), monday))
        assertNull(BriefingText.parse(HttpResult.Status(500, ""), monday))
        assertNull(BriefingText.parse(HttpResult.Ok(res("briefing-mon-1800.json").replace(Regex("\"speech\": \"[^\"]*\""), "\"speech\": \" \"")), monday))
    }
}
