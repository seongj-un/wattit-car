package app.wattit.car.domain

import app.wattit.car.data.ApiJson
import app.wattit.car.data.ChargeTargetResponse
import app.wattit.car.data.HttpResult
import app.wattit.car.data.LeakCheckResponse
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** What the driver told the leak check: where and, at a public charger, how they pay. */
data class LeakInput(val place: String, val payment: String? = null, val chargerSpeed: String? = null) {
    val complete: Boolean get() = place == "home" || (payment != null && chargerSpeed != null)
}

/** Screens 05/06 ("돈이 새고 있어요") and the check before them. */
sealed interface LeakState {
    data object Hidden : LeakState

    /** Asks where the car is charging (and, at a public charger, how it pays) before checking. */
    data class Asking(val input: LeakInput) : LeakState

    data class Loading(val input: LeakInput) : LeakState

    data class Result(val input: LeakInput, val response: LeakCheckResponse) : LeakState

    /** The battery is already full (the server only takes `soc_now` below 100); decided on the device. */
    data object Full : LeakState

    /** The car did not give its values. */
    data object NoCar : LeakState

    data class Failed(val input: LeakInput, val offline: Boolean) : LeakState
}

/** Screen 03, how far to charge. */
sealed interface TargetState {
    data object Hidden : TargetState
    data object Loading : TargetState

    /** [tripKm] and [efficiency] are what was sent (null when unknown); [socNow] is shown on the gauge. */
    data class Ready(
        val response: ChargeTargetResponse,
        val tripKm: Double?,
        val tripFromNavi: Boolean,
        val efficiency: Double?,
        val socNow: Int?,
        val usualTarget: Int,
    ) : TargetState

    data object NoCar : TargetState
    data class Failed(val offline: Boolean) : TargetState
}

object LeakText {
    fun parse(result: HttpResult): LeakCheckResponse? =
        (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseLeakCheck(it.body) }.getOrNull() }

    fun paymentLabel(payment: String?): String = when (payment) {
        "member" -> "회원가"
        "roaming" -> "로밍가"
        "nonmember" -> "비회원가"
        else -> "결제 방식"
    }

    fun speedLabel(speed: String?): String = when (speed) {
        "fast" -> "급속"
        "slow" -> "완속"
        else -> ""
    }

    /** "약 37kWh" (10 kWh or more as a whole number, below that one decimal), as the server says it. */
    fun energy(kwh: Double): String {
        val symbols = DecimalFormatSymbols(Locale.KOREA)
        val text = if (kwh >= 10) DecimalFormat("#,##0", symbols).format(kwh) else DecimalFormat("0.0", symbols).format(kwh)
        return "약 ${text}kWh"
    }

    /** Band name for an hourly price band. */
    fun bandLabel(band: String): String = when (band) {
        "light" -> "경부하"
        "middle" -> "중간부하"
        "peak" -> "최대부하"
        else -> band
    }
}

object TargetText {
    fun parse(result: HttpResult): ChargeTargetResponse? =
        (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseChargeTarget(it.body) }.getOrNull() }

    private val oneDecimal = DecimalFormat("#,##0.#", DecimalFormatSymbols(Locale.KOREA))

    /** "260km", "128.8km". */
    fun km(value: Double): String = oneDecimal.format(value) + "km"

    /** Headline from the server's target and reason, split around the navy target. */
    fun headline(state: TargetState.Ready): Headline {
        val target = "${state.response.socTarget}%"
        return when (state.response.reason) {
            "long_trip" -> Headline("${state.tripKm?.let(::km) ?: "다음 이동"}를 가시려면 ", target, "까지 채우세요.")
            "daily" -> Headline("평소처럼 ", target, "까지만 채우면 충분해요.")
            "insufficient" -> Headline("", target, "로 채워도 모자라요.")
            else -> Headline("평소처럼 ", target, "를 권해요.")
        }
    }

    /** The line under the big number. */
    fun subLine(state: TargetState.Ready): String = when (state.response.reason) {
        "unknown" -> if (state.tripKm == null) "다음 이동 거리를 몰라 평소 목표로 정했어요" else "전비를 몰라 평소 목표로 정했어요"
        "insufficient" -> "가는 길에 급속충전을 한 번 하세요"
        else -> "평소 목표 ${state.usualTarget}%"
    }

    /** "70.0%" for the needed share, or null when the server could not compute it. */
    fun needed(state: TargetState.Ready): String? = state.response.neededSoc?.let { "%.1f%%".format(Locale.ROOT, it) }
}
