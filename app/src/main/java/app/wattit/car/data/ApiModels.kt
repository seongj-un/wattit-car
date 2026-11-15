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
    /** Pending saving to confirm once the car is seen charged (only with a device token). */
    @SerialName("saving_id") val savingId: String? = null,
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

@Serializable
data class ChargerOut(
    @SerialName("charger_id") val chargerId: String = "",
    val type: String? = null,
    @SerialName("capacity_kw") val capacityKw: Double? = null,
    /** Public API status code as sent; only "2" means free. */
    val status: String? = null,
)

/** One station of `GET /api/chargers` (sorted nearest first). */
@Serializable
data class StationOut(
    @SerialName("station_id") val stationId: String,
    val name: String,
    val address: String? = null,
    val lat: Double,
    val lng: Double,
    @SerialName("distance_m") val distanceM: Int? = null,
    val operator: String? = null,
    val chargers: List<ChargerOut> = emptyList(),
    @SerialName("status_age_min") val statusAgeMin: Int? = null,
    val stale: Boolean? = null,
)

@Serializable
data class LatLng(val lat: Double, val lng: Double)

/** `POST /api/car/chargers/along-route` request. */
@Serializable
data class RouteChargersRequest(
    val origin: LatLng,
    val destination: LatLng,
    @SerialName("route_points") val routePoints: List<LatLng> = emptyList(),
    @SerialName("soc_now") val socNow: Int,
    @SerialName("arrival_soc") val arrivalSoc: Double? = null,
    @SerialName("remain_distance_m") val remainDistanceM: Int? = null,
    @SerialName("efficiency_km_per_kwh") val efficiencyKmPerKwh: Double? = null,
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int? = null,
)

@Serializable
data class RouteCharger(
    @SerialName("station_id") val stationId: String,
    val name: String,
    /** Station address, or null when the cache has none. */
    val address: String? = null,
    val lat: Double,
    val lng: Double,
    @SerialName("along_m") val alongM: Int? = null,
    @SerialName("offset_m") val offsetM: Int? = null,
    @SerialName("distance_m") val distanceM: Int,
    @SerialName("available_count") val availableCount: Int,
    @SerialName("max_kw") val maxKw: Double? = null,
    @SerialName("est_soc") val estSoc: Double? = null,
    val reachable: Boolean? = null,
    @SerialName("runs_out") val runsOut: Boolean? = null,
    @SerialName("status_age_min") val statusAgeMin: Int? = null,
    val stale: Boolean? = null,
)

/** An action the server suggests: add_waypoint, navigate, ask, set_reservation. */
@Serializable
data class CarAction(
    val type: String,
    @SerialName("station_id") val stationId: String? = null,
    val name: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    /** Station address for the navigation's RouteInfo; null when the cache has none. */
    val address: String? = null,
    val question: String? = null,
    @SerialName("start_hhmm") val startHhmm: String? = null,
    @SerialName("end_hhmm") val endHhmm: String? = null,
)

@Serializable
data class RouteChargersResponse(
    @SerialName("need_charge") val needCharge: Boolean? = null,
    val chargers: List<RouteCharger> = emptyList(),
    val speech: String,
    val actions: List<CarAction> = emptyList(),
    @SerialName("coverage_note") val coverageNote: String? = null,
    @SerialName("route_m") val routeM: Int? = null,
)

@Serializable
data class SavingsByCause(
    @SerialName("time_won") val timeWon: Int = 0,
    @SerialName("payment_won") val paymentWon: Int = 0,
)

/** `GET /api/car/savings/summary?month=YYYY-MM`: confirmed savings only, months and years in KST. */
@Serializable
data class SavingsSummary(
    val month: String,
    @SerialName("month_won") val monthWon: Int,
    @SerialName("month_count") val monthCount: Int,
    val year: Int,
    @SerialName("year_won") val yearWon: Int,
    @SerialName("year_count") val yearCount: Int,
    @SerialName("total_won") val totalWon: Int,
    @SerialName("by_cause") val byCause: SavingsByCause = SavingsByCause(),
    val speech: String,
    val note: String,
)

/** `GET /api/car/departures/suggest?date=YYYY-MM-DD`. */
@Serializable
data class DepartureSuggestion(
    val date: String,
    @SerialName("suggested_depart_at") val suggestedDepartAt: String? = null,
    /** `high` or `low`; null without a suggestion. */
    val confidence: String? = null,
    @SerialName("basis_count") val basisCount: Int = 0,
    /** `weekday` or `weekend_holiday`. */
    @SerialName("day_type") val dayType: String,
    val speech: String,
)

@Serializable
data class DepartureRequest(
    @SerialName("departed_at") val departedAt: String,
    val source: String = "observed",
)

@Serializable
data class VoiceTurn(
    /** `driver` or `wattit`. */
    val role: String,
    val text: String,
)

/** `context` of `POST /api/car/voice`: car values only; unknown ones are left out. */
@Serializable
data class VoiceContext(
    @SerialName("soc_now") val socNow: Int,
    @SerialName("battery_capacity_wh") val batteryCapacityWh: Int,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("arrival_soc") val arrivalSoc: Double? = null,
    val destination: LatLng? = null,
    @SerialName("remain_distance_m") val remainDistanceM: Int? = null,
    @SerialName("route_points") val routePoints: List<LatLng>? = null,
    @SerialName("efficiency_km_per_kwh") val efficiencyKmPerKwh: Double? = null,
    @SerialName("charger_kw") val chargerKw: Double? = null,
    val place: String? = null,
)

@Serializable
data class VoiceRequest(
    val text: String? = null,
    val trigger: String? = null,
    val history: List<VoiceTurn> = emptyList(),
    val context: VoiceContext,
)

@Serializable
data class VoiceResponse(
    val speech: String,
    val actions: List<CarAction> = emptyList(),
    val fallback: Boolean = false,
    @SerialName("saving_id") val savingId: String? = null,
)

/** 429 and 501 bodies of the voice API carry a sentence to read. */
@Serializable
data class VoiceRefusal(val detail: String? = null, val speech: String? = null)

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

    fun parseStations(body: String): List<StationOut> = json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(StationOut.serializer()), body)

    fun encodeRouteChargers(request: RouteChargersRequest): String = json.encodeToString(RouteChargersRequest.serializer(), request)

    fun parseRouteChargers(body: String): RouteChargersResponse = json.decodeFromString(RouteChargersResponse.serializer(), body)

    fun parseSavings(body: String): SavingsSummary = json.decodeFromString(SavingsSummary.serializer(), body)

    fun parseSuggestion(body: String): DepartureSuggestion = json.decodeFromString(DepartureSuggestion.serializer(), body)

    fun encodeDeparture(request: DepartureRequest): String = json.encodeToString(DepartureRequest.serializer(), request)

    fun encodeVoice(request: VoiceRequest): String = json.encodeToString(VoiceRequest.serializer(), request)

    fun parseVoice(body: String): VoiceResponse = json.decodeFromString(VoiceResponse.serializer(), body)

    fun parseVoiceRefusal(body: String): VoiceRefusal = json.decodeFromString(VoiceRefusal.serializer(), body)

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
