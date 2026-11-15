package app.wattit.car.domain

import app.wattit.car.data.LeakCheckResponse
import app.wattit.car.data.StationOut
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** The three functions in `assets/schema.json`. Names are the intent actions Gleo AI sends. */
enum class GleoFunction { GET_CHARGE_PLAN, FIND_EMPTY_CHARGER, CHECK_MONEY_LEAK }

/** A Gleo Action: the function and its parameters as strings. */
data class GleoCall(val function: GleoFunction, val params: Map<String, String>)

/** The callback to Gleo AI: `status` is `success` or `fail`, [message] is English (Gleo AI words it for the driver). */
data class GleoReply(val functionName: String, val status: String, val message: String) {
    fun json(): String = buildJsonObject {
        put("functionName", functionName)
        put("status", status)
        put("message", message)
    }.toString()

    companion object {
        fun success(function: GleoFunction, message: String) = GleoReply(function.name, "success", message)
        fun fail(function: GleoFunction, message: String) = GleoReply(function.name, "fail", message)
    }
}

/**
 * Reading Gleo Actions and writing the English callback messages. Every number in a message is a server
 * value already on screen; nothing is computed here.
 */
object Gleo {
    const val RESPONSE_ACTION = "ai.pleos.playground.intent.action.APP_ACTION_RESPONSE"
    const val PARAM_EXTRA = "ACTION_PARAM"

    /** Gleo AI waits about 7 seconds for the callback; answer before that. */
    const val ANSWER_LIMIT_MS = 6_500L

    private val lenient = Json { isLenient = true }

    /**
     * The guide shows `ACTION_PARAM` as a JSON string, sometimes quoted once more, sometimes wrapped in
     * `actionParameters`, and also says each parameter may come as its own extra. All of these are read;
     * [extras] are the other string extras of the intent.
     */
    fun parse(action: String?, actionParam: String?, extras: Map<String, String> = emptyMap()): GleoCall? {
        val function = GleoFunction.entries.firstOrNull { it.name == action } ?: return null
        val params = extras.filterKeys { it != PARAM_EXTRA }.toMutableMap()
        objectOf(actionParam)?.let { obj ->
            val inner = (obj["actionParameters"] as? JsonObject) ?: obj
            inner.forEach { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { params[key] = it } }
        }
        return GleoCall(function, params)
    }

    private fun objectOf(raw: String?): JsonObject? {
        var text = raw?.trim() ?: return null
        repeat(2) {
            val element = runCatching { lenient.parseToJsonElement(text) }.getOrNull() ?: return null
            if (element is JsonObject) return element
            val inner = (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            text = inner.trim()
        }
        return runCatching { lenient.parseToJsonElement(text).jsonObject }.getOrNull()
    }

    /** "HH:MM" from the departTime parameter, or null. */
    fun departTime(call: GleoCall): java.time.LocalTime? =
        call.params["departTime"]?.trim()?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }

    fun planReply(plan: PlanState): GleoReply {
        val f = GleoFunction.GET_CHARGE_PLAN
        return when (plan) {
            is PlanState.Ready -> {
                val r = plan.response.reservation
                val saving = plan.response.savingsWon?.takeIf { it > 0 }
                if (r == null) {
                    GleoReply.success(f, "A charging plan to ${plan.socTarget}% is on the screen.")
                } else {
                    GleoReply.success(
                        f,
                        "Set the car's charging reservation from ${r.startHhmm} to ${r.endHhmm} to reach ${plan.socTarget}%" +
                            (saving?.let { ", saving about $it won compared with charging right away." } ?: "."),
                    )
                }
            }
            is PlanState.NotNeeded -> GleoReply.success(f, "No charging needed: the battery is at ${plan.socNow}%, at or above the ${plan.socTarget}% target.")
            PlanState.Offline -> GleoReply.fail(f, "The Watt it server could not be reached.")
            PlanState.VehicleUnavailable, PlanState.CapacityUnknown -> GleoReply.fail(f, "The car's battery values could not be read.")
            else -> GleoReply.fail(f, "The charging plan could not be calculated.")
        }
    }

    fun chargersReply(stations: List<StationOut>?, fastOnly: Boolean): GleoReply {
        val f = GleoFunction.FIND_EMPTY_CHARGER
        val kind = if (fastOnly) "fast charger" else "charger"
        if (stations == null) return GleoReply.fail(f, "Nearby chargers could not be loaded.")
        val first = stations.firstOrNull() ?: return GleoReply.success(f, "No free $kind was found within 10 km.")
        val free = first.chargers.count { it.status == "2" }
        val distance = first.distanceM?.let { " ${it} m away," } ?: ""
        return GleoReply.success(f, "Nearest free $kind: ${first.name},$distance $free of ${first.chargers.size} chargers free. It is on the screen; say or press guide to go there.")
    }

    fun leakReply(response: LeakCheckResponse?, failed: Boolean): GleoReply {
        val f = GleoFunction.CHECK_MONEY_LEAK
        if (response == null) {
            return GleoReply.fail(f, if (failed) "The money leak check could not be done." else "Choose the payment method and charger speed on the screen.")
        }
        if (!response.leaking) return GleoReply.success(f, "Charging now is fine; no money is leaking.")
        val start = response.reservation?.startHhmm
        return GleoReply.success(
            f,
            when (response.cause) {
                "payment" -> "Paying this way costs about ${response.leakWon} won more than the member price for this charge."
                else -> "Charging now costs about ${response.leakWon} won more" + (start?.let { " than charging from $it." } ?: ".")
            },
        )
    }
}
