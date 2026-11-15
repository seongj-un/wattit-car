package app.wattit.car.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

sealed interface HttpResult {
    /** [note] is the decoded `X-Status-Note` header (why an empty charger list is empty), when sent. */
    data class Ok(val body: String, val note: String? = null) : HttpResult
    /** A non-2xx answer. [retryAfterSeconds] is the `Retry-After` header when the server sent one. */
    data class Status(val code: Int, val body: String, val retryAfterSeconds: Long? = null) : HttpResult
    data class Failed(val cause: IOException) : HttpResult
}

/**
 * Minimal HTTP client on HttpURLConnection: a handful of JSON endpoints do not justify an HTTP library.
 * Nothing here logs: request bodies hold the car's values and the Authorization header holds the device token.
 */
class WattitApi(private val baseUrl: String) {

    suspend fun plan(request: PlanRequest, token: String? = null): HttpResult =
        send("POST", "/api/car/plan", ApiJson.encodePlanRequest(request), token)

    suspend fun timeline(day: String, mode: String): HttpResult =
        send("GET", "/api/timeline?day=$day&mode=$mode", null, null)

    suspend fun registerDevice(): HttpResult = send("POST", "/api/car/devices", null, null)

    suspend fun briefing(request: BriefingRequest, token: String?): HttpResult =
        send("POST", "/api/car/briefing", ApiJson.encodeBriefingRequest(request), token)

    suspend fun leakCheck(request: LeakCheckRequest, token: String?): HttpResult =
        send("POST", "/api/car/leak-check", ApiJson.encodeLeakCheck(request), token)

    /** Nearby stations; [availableOnly] and [minKw] must hold for the same charger. Location is not stored by the server. */
    suspend fun chargers(lat: Double, lng: Double, radiusM: Int, availableOnly: Boolean, minKw: Double?): HttpResult {
        val query = buildString {
            append("lat=").append(lat).append("&lng=").append(lng).append("&radius_m=").append(radiusM)
            if (availableOnly) append("&available_only=true")
            if (minKw != null) append("&min_kw=").append(minKw)
        }
        return send("GET", "/api/chargers?$query", null, null)
    }

    suspend fun routeChargers(request: RouteChargersRequest): HttpResult =
        send("POST", "/api/car/chargers/along-route", ApiJson.encodeRouteChargers(request), null)

    suspend fun savingsSummary(month: String, token: String): HttpResult =
        send("GET", "/api/car/savings/summary?month=$month", null, token)

    /** [savingId] is the server's UUID; anything else is not sent. */
    suspend fun confirmSaving(savingId: String, token: String): HttpResult {
        if (!UUID_PATTERN.matches(savingId)) return HttpResult.Status(404, "")
        return send("POST", "/api/car/savings/$savingId/confirm", null, token)
    }

    suspend fun postDeparture(departedAt: String, token: String): HttpResult =
        send("POST", "/api/car/departures", ApiJson.encodeDeparture(DepartureRequest(departedAt)), token)

    suspend fun deleteDepartures(token: String): HttpResult = send("DELETE", "/api/car/departures", null, token)

    suspend fun suggestDeparture(date: String, token: String): HttpResult =
        send("GET", "/api/car/departures/suggest?date=$date", null, token)

    suspend fun voice(request: VoiceRequest, token: String): HttpResult =
        send("POST", "/api/car/voice", ApiJson.encodeVoice(request), token)

    suspend fun chargeTarget(request: ChargeTargetRequest): HttpResult =
        send("POST", "/api/car/charge-target", ApiJson.encodeChargeTarget(request), null)

    internal suspend fun send(method: String, path: String, body: String?, token: String?): HttpResult =
        withContext(Dispatchers.IO) {
            val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/json")
                if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                } else if (method == "POST") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(0)
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code in 200..299) {
                    val note = connection.getHeaderField("X-Status-Note")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                    HttpResult.Ok(text, note?.takeIf { it.isNotBlank() })
                } else {
                    HttpResult.Status(code, text, connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
                }
            } catch (e: IOException) {
                HttpResult.Failed(e)
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 15_000
    }
}

private val UUID_PATTERN = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
