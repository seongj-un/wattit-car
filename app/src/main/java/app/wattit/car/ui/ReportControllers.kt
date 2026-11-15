package app.wattit.car.ui

import app.wattit.car.data.ApiJson
import app.wattit.car.data.DepartureSuggestion
import app.wattit.car.data.HttpResult
import app.wattit.car.data.SavingsSummary
import app.wattit.car.domain.KST
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime

/** Why a screen that needs the device token could not load. */
enum class TokenFailure {
    /** No token yet (registration failed, offline or the per-IP limit). */
    NO_TOKEN,
    OFFLINE,
    SERVER,
}

internal fun tokenFailure(result: HttpResult?): TokenFailure = when (result) {
    null -> TokenFailure.NO_TOKEN
    is HttpResult.Failed -> TokenFailure.OFFLINE
    is HttpResult.Status -> if (result.code == 401) TokenFailure.NO_TOKEN else TokenFailure.SERVER
    is HttpResult.Ok -> TokenFailure.SERVER
}

sealed interface SavingsState {
    data object Loading : SavingsState
    data class Failed(val month: YearMonth, val failure: TokenFailure) : SavingsState

    /** [monthsWon] holds each month of the year that was asked for (null when that month could not be read). */
    data class Ready(val month: YearMonth, val summary: SavingsSummary, val monthsWon: Map<Int, Int?>) : SavingsState
}

/**
 * Screen 09: `GET /api/car/savings/summary` for the chosen month, then once per month of that year for the
 * chart (the spec's "월마다 호출"; the API has no per-month list). Months after the current one are not asked.
 * Answers are kept until the tab is opened again. Not retried on its own (the driver opened it).
 */
class SavingsController(
    private val scope: CoroutineScope,
    private val authed: suspend (suspend (String) -> HttpResult) -> HttpResult?,
    private val summaryCall: suspend (month: String, token: String) -> HttpResult,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(KST) },
) {
    private val _state = MutableStateFlow<SavingsState>(SavingsState.Loading)
    val state: StateFlow<SavingsState> = _state.asStateFlow()
    private val cache = mutableMapOf<YearMonth, SavingsSummary>()
    private var job: Job? = null

    val thisMonth: YearMonth get() = YearMonth.from(clock().withZoneSameInstant(KST))

    /** Opening the tab: fresh numbers for the current month. */
    fun open() {
        cache.clear()
        show(thisMonth)
    }

    fun show(month: YearMonth) {
        if (month.isAfter(thisMonth) || month.year < 1) return
        job?.cancel()
        _state.value = SavingsState.Loading
        job = scope.launch {
            val summary = fetch(month)
            if (summary !is Fetched.Ok) {
                _state.value = SavingsState.Failed(month, (summary as Fetched.Error).failure)
                return@launch
            }
            val last = if (month.year == thisMonth.year) thisMonth.monthValue else 12
            val months = (1..12).associateWith { m -> if (m == month.monthValue) summary.value.monthWon else null }.toMutableMap()
            _state.value = SavingsState.Ready(month, summary.value, months.filterKeys { it <= last })
            for (m in 1..last) {
                if (m == month.monthValue) continue
                val other = fetch(YearMonth.of(month.year, m))
                months[m] = (other as? Fetched.Ok)?.value?.monthWon
                _state.value = SavingsState.Ready(month, summary.value, months.filterKeys { it <= last })
            }
        }
    }

    fun previous() {
        (current())?.let { show(it.minusMonths(1)) }
    }

    fun following() {
        (current())?.let { show(it.plusMonths(1)) }
    }

    private fun current(): YearMonth? = when (val s = _state.value) {
        is SavingsState.Ready -> s.month
        is SavingsState.Failed -> s.month
        SavingsState.Loading -> null
    }

    private sealed interface Fetched {
        data class Ok(val value: SavingsSummary) : Fetched
        data class Error(val failure: TokenFailure) : Fetched
    }

    private suspend fun fetch(month: YearMonth): Fetched {
        cache[month]?.let { return Fetched.Ok(it) }
        val result = authed { token -> summaryCall(month.toString(), token) }
        val parsed = (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseSavings(it.body) }.getOrNull() }
            ?: return Fetched.Error(tokenFailure(result))
        cache[month] = parsed
        return Fetched.Ok(parsed)
    }
}

sealed interface DepartureState {
    data object Hidden : DepartureState
    data object Loading : DepartureState
    data class Failed(val failure: TokenFailure) : DepartureState

    /** [picked] is the time on the right panel; it starts at the suggestion (or 08:00, the plan's default). */
    data class Ready(val suggestion: DepartureSuggestion, val picked: LocalTime) : DepartureState {
        val suggested: ZonedDateTime? get() = suggestion.suggestedDepartAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
    }
}

/**
 * Screen 11: tomorrow's usual departure from `GET /api/car/departures/suggest`. Using a time replans with
 * that `depart_at`; the server keeps it as a stated departure. Picking moves in 10-minute steps.
 */
class DepartureController(
    private val scope: CoroutineScope,
    private val authed: suspend (suspend (String) -> HttpResult) -> HttpResult?,
    private val suggestCall: suspend (date: String, token: String) -> HttpResult,
    private val clock: () -> ZonedDateTime = { ZonedDateTime.now(KST) },
) {
    private val _state = MutableStateFlow<DepartureState>(DepartureState.Hidden)
    val state: StateFlow<DepartureState> = _state.asStateFlow()
    private var job: Job? = null

    fun open() {
        job?.cancel()
        _state.value = DepartureState.Loading
        job = scope.launch {
            val date = tomorrow()
            val result = authed { token -> suggestCall(date.toString(), token) }
            val suggestion = (result as? HttpResult.Ok)?.let { runCatching { ApiJson.parseSuggestion(it.body) }.getOrNull() }
            _state.value = if (suggestion == null) {
                DepartureState.Failed(tokenFailure(result))
            } else {
                val at = suggestion.suggestedDepartAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
                DepartureState.Ready(suggestion, at?.withZoneSameInstant(KST)?.toLocalTime() ?: DEFAULT)
            }
        }
    }

    fun pick(time: LocalTime) {
        val ready = _state.value as? DepartureState.Ready ?: return
        _state.value = ready.copy(picked = time.withSecond(0).withNano(0))
    }

    fun step(minutes: Long) {
        val ready = _state.value as? DepartureState.Ready ?: return
        pick(ready.picked.plusMinutes(minutes))
    }

    /** The departure for [time] on the suggestion's date (tomorrow), in KST. */
    fun departure(time: LocalTime): ZonedDateTime {
        val ready = _state.value as? DepartureState.Ready
        val date = ready?.suggestion?.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: tomorrow()
        return ZonedDateTime.of(date, time, KST)
    }

    fun close() {
        job?.cancel()
        _state.value = DepartureState.Hidden
    }

    private fun tomorrow(): LocalDate = clock().withZoneSameInstant(KST).toLocalDate().plusDays(1)

    companion object {
        val DEFAULT: LocalTime = LocalTime.of(8, 0)
    }
}
