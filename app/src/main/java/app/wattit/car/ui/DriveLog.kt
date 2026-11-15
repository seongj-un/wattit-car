package app.wattit.car.ui

import app.wattit.car.car.CarSource
import app.wattit.car.car.GearWatcher
import app.wattit.car.data.DriveLogStore
import app.wattit.car.data.HttpResult
import app.wattit.car.domain.KST
import app.wattit.car.domain.Departure
import app.wattit.car.domain.RetryBackoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime

/**
 * The two records the app sends on its own (car app guide, section 1):
 * - the day's first P release as an observed departure (`POST /api/car/departures`), at most once per KST
 *   date, queued when it cannot be sent;
 * - the confirmation of the saving the driver last heard (`POST /api/car/savings/{id}/confirm`), only when
 *   the battery at this start is above the battery stored when the car was last put in P.
 *
 * Retries follow guide section 4: 5xx and offline back off while the app runs, 429 waits `Retry-After`,
 * 401 (after one new token), 404, 410 and 422 drop the record. What is left goes out at the next start.
 */
class DriveLog(
    private val scope: CoroutineScope,
    private val gear: GearWatcher,
    private val car: CarSource,
    private val store: DriveLogStore,
    /** Runs a call with the device token (DeviceTokens.authed); null without a token. */
    private val authed: suspend (suspend (String) -> HttpResult) -> HttpResult?,
    private val postDeparture: suspend (departedAt: String, token: String) -> HttpResult,
    private val confirmSaving: suspend (savingId: String, token: String) -> HttpResult,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(KST) },
    private val backoff: RetryBackoff = RetryBackoff(),
) {
    private val sending = Mutex()
    private var lastParked: Boolean? = null
    private var retry: Job? = null

    fun start() {
        scope.launch {
            confirmIfCharged()
            flushDepartures()
        }
        scope.launch {
            gear.start { parked -> scope.launch { onGear(parked) } }
        }
    }

    /** A plan, briefing or leak result with a pending saving was shown or read to the driver; the latest wins. */
    fun offer(savingId: String?) {
        if (savingId != null) store.pendingSavingId = savingId
    }

    internal suspend fun onGear(parked: Boolean) {
        val before = lastParked
        lastParked = parked
        when {
            // Only a change seen from P counts; an app started while driving has no departure to report.
            before == true && !parked -> departed(clock())
            before == false && parked -> car.read().socPercent?.let { store.parkedSoc = it }
        }
    }

    private suspend fun departed(at: ZonedDateTime) {
        val day = at.withZoneSameInstant(KST).toLocalDate().toString()
        if (store.lastDepartureDay == day) return
        store.lastDepartureDay = day
        store.pendingDepartures = store.pendingDepartures + Departure.iso(at)
        flushDepartures()
    }

    internal suspend fun flushDepartures(): Unit = sending.withLock {
        // The server keeps 90 days; older ones would get a 422.
        val oldest = clock().minusDays(89)
        var queue = store.pendingDepartures.filter { runCatching { ZonedDateTime.parse(it).isAfter(oldest) }.getOrDefault(false) }
        store.pendingDepartures = queue
        // The server takes 10 a day per device; a longer backlog goes out over the next days.
        var sent = 0
        while (queue.isNotEmpty() && sent < DAILY_MAX) {
            val result = authed { token -> postDeparture(queue.first(), token) } ?: return@withLock
            when (outcome(result)) {
                Outcome.DONE, Outcome.DROP -> {
                    queue = queue.drop(1)
                    store.pendingDepartures = queue
                    sent++
                    backoff.reset()
                }
                Outcome.LATER -> {
                    later(result) { flushDepartures() }
                    return@withLock
                }
            }
        }
    }

    internal suspend fun confirmIfCharged() {
        val id = store.pendingSavingId ?: return
        val parkedAt = store.parkedSoc ?: return
        val soc = car.read().socPercent ?: return
        // The guide's only confirmation rule: the battery rose while the car was off.
        if (soc <= parkedAt) return
        val result = authed { token -> confirmSaving(id, token) } ?: return
        when (outcome(result)) {
            Outcome.DONE, Outcome.DROP -> {
                if (store.pendingSavingId == id) store.pendingSavingId = null
                store.parkedSoc = null
            }
            Outcome.LATER -> later(result) { confirmIfCharged() }
        }
    }

    private fun later(result: HttpResult, again: suspend () -> Unit) {
        val waitMs = (result as? HttpResult.Status)?.retryAfterSeconds?.takeIf { result.code == 429 }?.let { it * 1000 }
            ?: backoff.nextDelayMs()
        retry?.cancel()
        retry = scope.launch {
            delay(waitMs)
            again()
        }
    }

    fun stop() {
        retry?.cancel()
        gear.stop()
    }

    private enum class Outcome { DONE, DROP, LATER }

    private fun outcome(result: HttpResult) = when (result) {
        is HttpResult.Ok -> Outcome.DONE
        is HttpResult.Failed -> Outcome.LATER
        is HttpResult.Status -> when {
            result.code == 429 || result.code >= 500 -> Outcome.LATER
            else -> Outcome.DROP
        }
    }

    companion object {
        const val DAILY_MAX = 10
    }
}
