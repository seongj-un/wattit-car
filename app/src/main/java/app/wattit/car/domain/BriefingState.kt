package app.wattit.car.domain

import app.wattit.car.data.ApiJson
import app.wattit.car.data.BriefingResponse
import app.wattit.car.data.HttpResult
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** What the ignition briefing (screen 04) shows. */
sealed interface BriefingState {
    data object Loading : BriefingState

    /** [sentences] is the server's `speech` split into the sentences that are read one by one. */
    data class Ready(val response: BriefingResponse, val sentences: List<String>, val today: LocalDate) : BriefingState

    /** Not shown (closed, or nothing to brief: no car values, no answer). */
    data object Closed : BriefingState
}

/** The headline split around its navy emphasis. */
data class Headline(val before: String, val emphasis: String, val after: String)

object BriefingText {

    /** Splits the server's speech after `.`, `?` or `!`, as the server builds it sentence by sentence. */
    fun sentences(speech: String): List<String> =
        speech.trim().split(Regex("(?<=[.?!])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** The briefing to show, or null when there is nothing to show (any failure closes the briefing). */
    fun parse(result: HttpResult, today: LocalDate): BriefingState.Ready? {
        if (result !is HttpResult.Ok) return null
        val response = runCatching { ApiJson.parseBriefing(result.body) }.getOrNull() ?: return null
        val sentences = sentences(response.speech)
        if (sentences.isEmpty()) return null
        return BriefingState.Ready(response, sentences, today)
    }

    fun soc(response: BriefingResponse): Int = response.tonight.socNow.roundToInt()

    /** "배터리가 32%라 오늘 밤 충전하세요." with "오늘 밤" in navy, from the server's numbers. */
    fun headline(response: BriefingResponse): Headline {
        val soc = soc(response)
        return if (response.tonight.needsCharging) {
            Headline("배터리가 $soc%라 ", "오늘 밤", " 충전하세요.")
        } else {
            Headline("배터리가 $soc%라 ", "오늘 밤은", " 충전 안 해도 돼요.")
        }
    }

    /** "22:00–03:19" when the server gave a reservation, else the battery level. */
    fun bigValue(response: BriefingResponse): String =
        response.tonight.reservation?.let { "${it.startHhmm}–${it.endHhmm}" } ?: "${soc(response)}%"

    /** "내일 오전 8시 출발 기준 예약", "평소처럼 내일 오전 7시 출발 기준 예약", or "지금 배터리". */
    fun subLine(response: BriefingResponse, today: LocalDate): String {
        val tonight = response.tonight
        val depart = tonight.departAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
        if (tonight.reservation == null || depart == null) return "지금 배터리"
        val local = depart.withZoneSameInstant(KST)
        val usual = if (tonight.departBasis == "usual") "평소처럼 " else ""
        return "$usual${KoreanTime.dayWord(local, today)} ${KoreanTime.spoken(local.hour, local.minute)} 출발 기준 예약"
    }

    /** "₩260.9" and, when it gets cheaper later today, "19:00부터 ₩190.4". */
    fun priceNow(response: BriefingResponse): Pair<String, String?> {
        val price = response.price
        val later = price.nextCheaperAt?.let { at ->
            val time = runCatching { ZonedDateTime.parse(at).withZoneSameInstant(KST) }.getOrNull()
            val next = price.nextCheaperPricePerKwh
            if (time != null && next != null) "%02d:%02d부터 %s".format(time.hour, time.minute, TariffText.won(next)) else null
        }
        return TariffText.won(price.pricePerKwh) to later
    }

    /** The saving to show, only with a reservation and above 0. */
    fun savingsWon(response: BriefingResponse): Int? =
        response.tonight.savingsWon?.takeIf { it > 0 && response.tonight.reservation != null }

    /** Departure the briefing assumed, to plan with the same one on screen 01. */
    fun departAt(response: BriefingResponse): ZonedDateTime? =
        response.tonight.departAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
}
