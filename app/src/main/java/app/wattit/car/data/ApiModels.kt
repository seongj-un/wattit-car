package app.wattit.car.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Request body for `POST /api/car/plan`. Every number shown on screen comes back from the server. */
@Serializable
data class PlanRequest(
    @SerialName("soc_now") val socNow: Int,
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int,
    @SerialName("soc_target") val socTarget: Int,
    @SerialName("charger_kw") val chargerKw: Double,
    @SerialName("plug_in_at") val plugInAt: String,
    @SerialName("depart_at") val departAt: String,
    val mode: String,
)

@Serializable
data class ChargePlan(
    val start: String,
    val end: String,
    @SerialName("energy_kwh") val energyKwh: Double,
    @SerialName("cost_won") val costWon: Int,
)

@Serializable
data class Reservation(
    @SerialName("start_at") val startAt: String,
    @SerialName("end_at") val endAt: String,
    @SerialName("start_hhmm") val startHhmm: String,
    @SerialName("end_hhmm") val endHhmm: String,
)

@Serializable
data class PlanResponse(
    @SerialName("needs_charging") val needsCharging: Boolean,
    val plan: ChargePlan? = null,
    @SerialName("savings_won") val savingsWon: Int? = null,
    val reservation: Reservation? = null,
    val speech: String,
)

@Serializable
data class HourPrice(
    val hour: Int,
    val band: String,
    @SerialName("price_per_kwh") val pricePerKwh: Double,
    /** Spring/fall weekend and holiday daytime discount hours. */
    val discounted: Boolean = false,
)

@Serializable
data class TimelineResponse(
    val day: String,
    val season: String,
    val hours: List<HourPrice>,
)

/** `POST /api/car/devices` answer. The token is shown once and never logged. */
@Serializable
data class DeviceResponse(
    @SerialName("device_id") val deviceId: String,
    @SerialName("device_token") val deviceToken: String,
)

/** Request body for `POST /api/car/briefing` (ignition on, once). */
@Serializable
data class BriefingRequest(
    @SerialName("soc_now") val socNow: Int,
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int,
    @SerialName("charger_kw") val chargerKw: Double,
    val mode: String,
)

@Serializable
data class BriefingPrice(
    val band: String,
    @SerialName("band_label") val bandLabel: String,
    @SerialName("price_per_kwh") val pricePerKwh: Double,
    val discounted: Boolean = false,
    @SerialName("next_cheaper_at") val nextCheaperAt: String? = null,
    @SerialName("next_cheaper_price_per_kwh") val nextCheaperPricePerKwh: Double? = null,
)

@Serializable
data class BriefingTonight(
    @SerialName("needs_charging") val needsCharging: Boolean,
    @SerialName("soc_now") val socNow: Double,
    @SerialName("depart_at") val departAt: String? = null,
    /** `usual` (this car's learned departure) or `default` (08:00 assumed). */
    @SerialName("depart_basis") val departBasis: String? = null,
    val reservation: Reservation? = null,
    @SerialName("savings_won") val savingsWon: Int? = null,
)

@Serializable
data class BriefingSavings(
    val month: String,
    @SerialName("month_won") val monthWon: Int,
    val year: Int,
    @SerialName("year_won") val yearWon: Int,
)

@Serializable
data class BriefingResponse(
    val price: BriefingPrice,
    val tonight: BriefingTonight,
    val savings: BriefingSavings? = null,
    val speech: String,
    @SerialName("saving_id") val savingId: String? = null,
)

/** `POST /api/car/leak-check` request. Home uses the charger and mode; public needs payment and speed. */
@Serializable
data class LeakCheckRequest(
    val place: String,
    @SerialName("soc_now") val socNow: Int,
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int,
    @SerialName("soc_target") val socTarget: Int,
    @SerialName("charger_kw") val chargerKw: Double? = null,
    val mode: String? = null,
    val payment: String? = null,
    @SerialName("charger_speed") val chargerSpeed: String? = null,
)

@Serializable
data class LeakCheckResponse(
    val leaking: Boolean,
    @SerialName("leak_won") val leakWon: Int,
    /** `time` (home) or `payment` (public); null when not leaking. */
    val cause: String? = null,
    @SerialName("energy_kwh") val energyKwh: Double,
    val plan: ChargePlan? = null,
    val reservation: Reservation? = null,
    @SerialName("unit_price_now") val unitPriceNow: Double? = null,
    @SerialName("unit_price_member") val unitPriceMember: Double? = null,
    val speech: String,
    @SerialName("saving_id") val savingId: String? = null,
)

/** `POST /api/car/charge-target` request; unknown values are left out. */
@Serializable
data class ChargeTargetRequest(
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int,
    @SerialName("efficiency_km_per_kwh") val efficiencyKmPerKwh: Double? = null,
    @SerialName("next_trip_km") val nextTripKm: Double? = null,
    @SerialName("soc_now") val socNow: Int? = null,
)

@Serializable
data class ChargeTargetResponse(
    @SerialName("soc_target") val socTarget: Int,
    /** `unknown`, `daily`, `long_trip` or `insufficient`. */
    val reason: String,
    @SerialName("needed_soc") val neededSoc: Double? = null,
    @SerialName("needs_charge_on_route") val needsChargeOnRoute: Boolean = false,
    val speech: String,
)

/** Error body: FastAPI sends either a string or a list of validation errors in `detail`. */
@Serializable
private data class StringDetail(val detail: String)

object ApiJson {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun encodePlanRequest(request: PlanRequest): String = json.encodeToString(PlanRequest.serializer(), request)

    fun parsePlan(body: String): PlanResponse = json.decodeFromString(PlanResponse.serializer(), body)

    fun parseTimeline(body: String): TimelineResponse = json.decodeFromString(TimelineResponse.serializer(), body)

    fun parseDevice(body: String): DeviceResponse = json.decodeFromString(DeviceResponse.serializer(), body)

    fun encodeBriefingRequest(request: BriefingRequest): String = json.encodeToString(BriefingRequest.serializer(), request)

    fun parseBriefing(body: String): BriefingResponse = json.decodeFromString(BriefingResponse.serializer(), body)

    fun encodeLeakCheck(request: LeakCheckRequest): String = json.encodeToString(LeakCheckRequest.serializer(), request)

    fun parseLeakCheck(body: String): LeakCheckResponse = json.decodeFromString(LeakCheckResponse.serializer(), body)

    fun encodeChargeTarget(request: ChargeTargetRequest): String = json.encodeToString(ChargeTargetRequest.serializer(), request)

    fun parseChargeTarget(body: String): ChargeTargetResponse = json.decodeFromString(ChargeTargetResponse.serializer(), body)

    /** The server's Korean message when `detail` is a string, otherwise null. */
    fun stringDetail(body: String): String? =
        runCatching { json.decodeFromString(StringDetail.serializer(), body).detail }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
}
