package app.wattit.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.wattit.car.car.NaviResult
import app.wattit.car.data.RouteCharger
import app.wattit.car.data.StationOut
import app.wattit.car.domain.BriefingText
import app.wattit.car.domain.ChargerFailure
import app.wattit.car.domain.ChargerFilter
import app.wattit.car.domain.ChargerText
import app.wattit.car.domain.ChargersState
import app.wattit.car.domain.RouteState

/** What screen 08 can ask for. */
class ChargersActions(
    val onFilter: (ChargerFilter) -> Unit,
    val onSelect: (Int) -> Unit,
    val onGuide: () -> Unit,
    val onRoute: () -> Unit,
    val onRetry: () -> Unit,
    val onOpenSettings: () -> Unit,
)

/** Screen 08: nearby chargers, nearest first, from `GET /api/chargers`. */
@Composable
fun ChargersScreen(ui: ChargersUi, nav: TopNav, actions: ChargersActions) {
    val chips = listOf(
        TopChip("보기", if (ui.filter.availableOnly) "지금 빈 곳만" else "전부"),
        TopChip("출력", if (ui.filter.fastOnly) "50kW 이상" else "완속 포함"),
    )
    TwoPanelScreen(nav, chips, leftWeight = 0.48f, left = { size ->
        when (val state = ui.state) {
            ChargersState.Loading -> LoadingPanel("주변 충전소를 찾는 중", size.stacked)
            is ChargersState.NoLocation -> StatusPanel(
                "주변 충전소",
                "지금 위치를 알 수 없어요",
                if (state.asked) "위치 권한이 없어 주변 충전소를 찾지 못했어요.\n권한을 허용하거나 내비에 목적지를 넣어 주세요." else "내비와 차량 위치를 읽지 못했어요.\n잠시 뒤 다시 시도해 주세요.",
                if (state.asked) PanelAction("권한 확인", actions.onOpenSettings) else PanelAction("다시 시도", actions.onRetry),
                if (state.asked) PanelAction("다시 시도", actions.onRetry) else null,
                size.stacked,
            )
            is ChargersState.Failed -> FailurePanel(state.failure, "주변 충전소", actions.onRetry, null, size.stacked)
            is ChargersState.Ready -> {
                val station = state.stations.getOrNull(ui.selected)
                if (station == null) {
                    EmptyChargers(ui.filter, state.note, actions, size.stacked)
                } else {
                    NearestStation(station, ui, actions, size)
                }
            }
        }
    }, right = { _ ->
        StationList(ui, actions)
    })
}

@Composable
private fun ColumnScope.NearestStation(station: StationOut, ui: ChargersUi, actions: ChargersActions, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    val headline = (inner / 15.5f).coerceIn(23f, 32f).sp
    val big = (inner / 3.3f).coerceIn(72f, 150f).sp
    val kind = if (ui.filter.fastOnly) "급속충전기" else "충전기"
    Eyebrow(if (ui.filter.availableOnly) "지금 꽂을 수 있는 곳만 골랐습니다" else "가까운 충전소부터 보여 드려요")
    val distance = station.distanceM?.let(ChargerText::distance)
    val lead = when {
        ui.selected != 0 -> "고른 충전소까지는 "
        ui.filter.availableOnly -> "가장 가까운 빈 $kind${josa(kind, "은 ", "는 ")}"
        else -> "가장 가까운 충전소는 "
    }
    if (distance != null) {
        Text(
            buildAnnotatedString {
                append(lead)
                withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(distance) }
            },
            style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
            modifier = Modifier.semantics { heading() },
        )
        BigNumber(distance, big)
    } else {
        Text(station.name, style = text(32, FontWeight.SemiBold).copy(fontSize = headline), modifier = Modifier.semantics { heading() })
    }
    Text(station.name, style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    station.address?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = text(17, color = Palette.Faint), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Push(size)
    HorizontalLine()
    val total = station.chargers.size
    DetailRow("지금 빈 충전기", if (ChargerText.unknownState(station)) "확인 안 됨" else "${ChargerText.freeCount(station)}대 / ${total}대")
    HorizontalLine()
    DetailRow("최고 출력", ChargerText.maxKw(station)?.let(ChargerText::kw) ?: "모름")
    NaviNote(ui.navi, station.name, guide = true)
    Spacer(Modifier.height(20.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PrimaryButton(PanelAction("길 안내", actions.onGuide), Modifier.weight(1f))
        SecondaryButton(PanelAction("경로 위 보기", actions.onRoute))
    }
}

@Composable
private fun EmptyChargers(filter: ChargerFilter, note: String?, actions: ChargersActions, stacked: Boolean) {
    val kind = if (filter.fastOnly) "50kW 이상 충전기" else "충전기"
    val title = if (filter.availableOnly) "주변 10km에 지금 빈 $kind${josa(kind, "이", "가")} 없어요" else "주변 10km에 충전소가 없어요"
    val body = note ?: if (filter.availableOnly) "조건을 넓히거나 경로 위 충전소를 찾아보세요." else "다른 곳에서 다시 찾아보세요."
    StatusPanel(
        "주변 충전소",
        title,
        body,
        if (filter.availableOnly) PanelAction("전부 보기", { actions.onFilter(filter.copy(availableOnly = false)) }) else PanelAction("다시 찾기", actions.onRetry),
        PanelAction("경로 위 보기", actions.onRoute),
        stacked,
    )
}

@Composable
private fun ColumnScope.StationList(ui: ChargersUi, actions: ChargersActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("가까운 순", style = text(22, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        Text("상태는 최근 수집 기준 · 실시간 아님", style = text(15, color = Palette.Faint))
    }
    Spacer(Modifier.height(18.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Segmented(
            listOf(true to "지금 빈 곳만", false to "전부"),
            ui.filter.availableOnly,
            { actions.onFilter(ui.filter.copy(availableOnly = it)) },
            Modifier.weight(1f),
        )
        Segmented(
            listOf(true to "50kW 이상", false to "완속 포함"),
            ui.filter.fastOnly,
            { actions.onFilter(ui.filter.copy(fastOnly = it)) },
            Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(22.dp))
    val stations = (ui.state as? ChargersState.Ready)?.stations.orEmpty()
    if (stations.isEmpty()) return
    TableHeader(listOf("충전소" to 2.4f, "거리" to 1f, "빈 / 전체" to 1f, "상태" to 0.9f))
    Column(Modifier.selectableGroup()) {
        stations.take(MAX_ROWS).forEachIndexed { i, station ->
            val unknown = ChargerText.unknownState(station)
            TableRow(selected = i == ui.selected, onClick = { actions.onSelect(i) }) {
                Column(Modifier.weight(2.4f)) {
                    Text(station.name, style = text(19, FontWeight.SemiBold, if (unknown) Palette.Muted else if (i == ui.selected) Palette.Navy else Palette.Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (unknown) "상태가 오래돼 비어 있는지 확인할 수 없어요" else ChargerText.maxKw(station)?.let(ChargerText::kw).orEmpty(),
                        style = text(15, color = Palette.Faint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Cell(station.distanceM?.let(ChargerText::distance) ?: "—", 1f, unknown)
                Cell(if (unknown) "— / ${station.chargers.size}" else "${ChargerText.freeCount(station)} / ${station.chargers.size}", 1f, unknown)
                Cell(ChargerText.age(station.statusAgeMin) ?: "—", 0.9f, unknown)
            }
        }
    }
}

/** What screen 07 can ask for. */
class RouteActions(
    val onSelect: (Int) -> Unit,
    val onAdd: () -> Unit,
    val onNext: () -> Unit,
    val onRetry: () -> Unit,
    val onClose: () -> Unit,
)

/** Screen 07: free fast chargers along the navigation's route, from `POST /api/car/chargers/along-route`. */
@Composable
fun RouteScreen(ui: RouteUi, nav: TopNav, actions: RouteActions) {
    val ready = ui.state as? RouteState.Ready
    val chips = buildList {
        if (ready != null) {
            add(TopChip("목적지", ready.destination.ifBlank { "목적지" }))
            ready.remainDistanceM?.let { add(TopChip("남은 거리", ChargerText.distance(it))) }
            ready.arrivalSoc?.let { add(TopChip("도착 예상", "$it%")) }
        }
    }
    TwoPanelScreen(nav, chips, leftWeight = 0.48f, left = { size ->
        when (val state = ui.state) {
            RouteState.Hidden, RouteState.Loading -> LoadingPanel("경로 위 충전소를 찾는 중", size.stacked)
            RouteState.NoRoute -> StatusPanel(
                "경로 위 충전소",
                "내비에 목적지가 없어요",
                "내비에서 목적지를 정하면\n가는 길의 빈 급속충전기를 찾아 드려요.",
                PanelAction("다시 찾기", actions.onRetry),
                PanelAction("주변 충전소", actions.onClose),
                size.stacked,
            )
            RouteState.NoCar -> StatusPanel(
                "경로 위 충전소",
                "배터리 잔량을 읽지 못했어요",
                "잔량 없이 경로 위 충전소를 찾지 않습니다.",
                PanelAction("다시 읽기", actions.onRetry),
                PanelAction("주변 충전소", actions.onClose),
                size.stacked,
            )
            is RouteState.Failed -> FailurePanel(state.failure, "경로 위 충전소", actions.onRetry, actions.onClose, size.stacked)
            is RouteState.Ready -> {
                val charger = state.response.chargers.getOrNull(ui.selected)
                if (charger == null) {
                    RouteEmpty(state, actions, size.stacked)
                } else {
                    RouteStation(state, charger, ui, actions, size)
                }
            }
        }
    }, right = { _ ->
        if (ready != null && ready.response.chargers.isNotEmpty()) RouteList(ready, ui.selected, actions)
    })
}

@Composable
private fun ColumnScope.RouteStation(state: RouteState.Ready, charger: RouteCharger, ui: RouteUi, actions: RouteActions, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    val headline = (inner / 15.5f).coerceIn(23f, 32f).sp
    val big = (inner / 3.3f).coerceIn(72f, 150f).sp
    Eyebrow(
        when (state.response.needCharge) {
            true -> "가는 길에 미리 충전하세요"
            false -> "충전 없이 도착할 수 있어요"
            null -> "경로 위 빈 급속충전기"
        },
    )
    // The server's first sentence, with its number in navy (the mock's "배터리가 8%예요").
    Text(
        emphasizeNumber(BriefingText.sentences(state.response.speech).firstOrNull().orEmpty()),
        style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
        modifier = Modifier.semantics { heading() },
    )
    BigNumber(ChargerText.distance(charger.distanceM), big)
    Text("앞 · ${charger.name}", style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    Push(size)
    HorizontalLine()
    DetailRow("지금 빈 급속충전기", listOfNotNull("${charger.availableCount}대", charger.maxKw?.let(ChargerText::kw)).joinToString(" · "))
    HorizontalLine()
    DetailRow("도착할 때 잔량", when {
        charger.runsOut == true -> "바닥날 수 있음"
        charger.estSoc != null -> "약 ${ChargerText.percent(charger.estSoc)}"
        else -> "모름"
    })
    if (charger.stale == true) {
        Text("충전기 상태는 ${ChargerText.age(charger.statusAgeMin) ?: "오래전"} 정보예요.", style = text(17, color = Palette.Muted), modifier = Modifier.padding(top = 8.dp))
    }
    NaviNote(ui.navi, charger.name, guide = false)
    Spacer(Modifier.height(20.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PrimaryButton(PanelAction("경유지로 추가", actions.onAdd), Modifier.weight(1f))
        if (state.response.chargers.size > 1) SecondaryButton(PanelAction("다른 충전소", actions.onNext))
    }
}

@Composable
private fun RouteEmpty(state: RouteState.Ready, actions: RouteActions, stacked: Boolean) {
    val sentences = BriefingText.sentences(state.response.speech)
    StatusPanel(
        "경로 위 충전소",
        sentences.firstOrNull().orEmpty(),
        (sentences.drop(1) + listOfNotNull(state.response.coverageNote)).distinct().joinToString("\n").ifBlank { null },
        PanelAction("다시 찾기", actions.onRetry),
        PanelAction("주변 충전소", actions.onClose),
        stacked,
    )
}

@Composable
private fun ColumnScope.RouteList(state: RouteState.Ready, selected: Int, actions: RouteActions) {
    val chargers = state.response.chargers.take(MAX_ROWS)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("경로 위 빈 급속충전기", style = text(22, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        val age = chargers.mapNotNull { it.statusAgeMin }.minOrNull()?.let(ChargerText::age)
        Text(listOfNotNull("50kW 이상", age?.let { "상태 $it" }).joinToString(" · "), style = text(15, color = Palette.Faint))
    }
    Spacer(Modifier.height(24.dp))
    RouteStrip(state, chargers, selected)
    Spacer(Modifier.height(24.dp))
    TableHeader(listOf("충전소" to 2.4f, "거리" to 1f, "빈 충전기" to 1f, "도착 잔량" to 1f))
    Column(Modifier.selectableGroup()) {
        chargers.forEachIndexed { i, c ->
            val out = c.runsOut == true
            TableRow(selected = i == selected, onClick = { actions.onSelect(i) }) {
                Column(Modifier.weight(2.4f)) {
                    Text(c.name, style = text(19, FontWeight.SemiBold, if (out) Palette.Muted else if (i == selected) Palette.Navy else Palette.Ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (out) "가는 동안 배터리가 바닥날 수 있어요" else c.maxKw?.let(ChargerText::kw).orEmpty(),
                        style = text(15, color = Palette.Faint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Cell(ChargerText.distance(c.distanceM), 1f, out)
                Cell("${c.availableCount}대", 1f, out)
                Cell(if (out) "—" else c.estSoc?.let(ChargerText::percent) ?: "—", 1f, out)
            }
        }
    }
    state.response.coverageNote?.let {
        Text(it, style = text(16, color = Palette.Muted), modifier = Modifier.padding(top = 14.dp))
    }
}

/**
 * The route as a line: now on the left, the destination on the right, each station placed by its distance
 * along the route over the route's length (both the server's). Labels alternate above and below.
 */
@Composable
private fun RouteStrip(state: RouteState.Ready, chargers: List<RouteCharger>, selected: Int) {
    val routeM = state.response.routeM?.takeIf { it > 0 } ?: return
    BoxWithConstraints(Modifier.fillMaxWidth().height(132.dp)) {
        val inset = 44.dp
        val track = maxWidth - inset * 2
        val lineY = 62.dp
        Box(Modifier.offset(x = inset, y = lineY).width(track).height(2.dp).background(Palette.Line))
        StripPoint(inset, lineY, "지금", "잔량 ${state.socNow}%", above = false, kind = PointKind.START)
        // The navigation's distance left; the server's route_m is a straight-line length and only places the dots.
        StripPoint(inset + track, lineY, state.destination.ifBlank { "목적지" }, state.remainDistanceM?.let(ChargerText::distance) ?: "도착", above = true, kind = PointKind.END)
        chargers.forEachIndexed { i, c ->
            val along = c.alongM ?: return@forEachIndexed
            val x = inset + track * (along.toFloat() / routeM).coerceIn(0.04f, 0.94f)
            StripPoint(x, lineY, shortName(c.name), ChargerText.distance(c.distanceM), above = i % 2 == 0, kind = if (i == selected) PointKind.SELECTED else PointKind.STATION)
        }
    }
}

private enum class PointKind { START, END, STATION, SELECTED }

@Composable
private fun StripPoint(x: Dp, lineY: Dp, name: String, sub: String, above: Boolean, kind: PointKind) {
    val dot = 18.dp
    val marker = when (kind) {
        PointKind.START -> Modifier.size(12.dp).background(Palette.Navy, CircleShape)
        PointKind.END -> Modifier.size(dot).background(Color.White).border(2.dp, Palette.Ink)
        PointKind.SELECTED -> Modifier.size(dot).background(Palette.Navy, CircleShape)
        PointKind.STATION -> Modifier.size(dot).background(Color.White, CircleShape).border(2.dp, Palette.Teal, CircleShape)
    }
    val size = if (kind == PointKind.START) 12.dp else dot
    Box(Modifier.offset(x = x - size / 2, y = lineY + 1.dp - size / 2).then(marker))
    val labelWidth = 120.dp
    Column(
        Modifier.width(labelWidth).offset(x = x - labelWidth / 2, y = if (above) lineY - 58.dp else lineY + 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(name, style = text(17, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(sub, style = text(14, color = Palette.Faint), maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** "여주휴게소(강릉방향)" → "여주": the mock's short label on the route line. */
internal fun shortName(name: String): String {
    val base = name.substringBefore('(').trim()
    val cut = listOf("휴게소", "졸음쉼터", "공영주차장", "주차장").firstNotNullOfOrNull { s -> base.indexOf(s).takeIf { it > 0 } }
    return (if (cut != null) base.substring(0, cut) else base).trim().take(8)
}

@Composable
private fun TableHeader(columns: List<Pair<String, Float>>) {
    Row(Modifier.fillMaxWidth().background(Palette.Track).padding(horizontal = 16.dp, vertical = 10.dp)) {
        columns.forEachIndexed { i, (label, weight) ->
            Text(label, style = text(15, color = Palette.Muted), textAlign = if (i == 0) TextAlign.Start else TextAlign.End, modifier = Modifier.weight(weight))
        }
    }
}

@Composable
private fun TableRow(selected: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (selected) Palette.TealFill.copy(alpha = 0.55f) else Color.Transparent)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        HorizontalLine()
    }
}

@Composable
private fun RowScope.Cell(value: String, weight: Float, muted: Boolean) {
    Text(value, style = text(19, color = if (muted) Palette.Faint else Palette.Ink), textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.weight(weight))
}

@Composable
internal fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(value, style = text(32, FontWeight.SemiBold))
    }
}

@Composable
internal fun BigNumber(value: String, size: androidx.compose.ui.unit.TextUnit) {
    Text(
        value,
        style = TextStyle(fontFamily = Pretendard, fontSize = size, fontWeight = FontWeight.Bold, color = Palette.Navy, letterSpacing = (-0.04).em, lineHeight = size * 1.05f),
        maxLines = 1,
        modifier = Modifier.padding(top = 10.dp),
    )
}

/** The navigation's answer to "길 안내" or "경유지로 추가", read out by screen readers. */
@Composable
private fun NaviNote(result: NaviResult?, name: String, guide: Boolean) {
    val message = when (result) {
        null -> return
        NaviResult.DONE -> if (guide) "내비가 길 안내를 시작했어요." else "내비에 경유지로 넣었어요."
        NaviResult.ASKED -> if (guide) "내비에 길 안내를 요청했어요." else "내비에 경유지 추가를 요청했어요."
        NaviResult.FAILED -> "내비에 넣지 못했어요. 내비에서 직접 검색해 주세요.\n검색어: $name"
    }
    Text(
        message,
        style = text(18, FontWeight.SemiBold, if (result == NaviResult.FAILED) Palette.Ink else Palette.TealText),
        modifier = Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun FailurePanel(failure: ChargerFailure, eyebrow: String, onRetry: () -> Unit, onClose: (() -> Unit)?, stacked: Boolean) {
    val (title, body) = when (failure) {
        ChargerFailure.OFFLINE -> "서버에 닿지 않아요" to "인터넷 연결을 확인하고 다시 시도해 주세요."
        ChargerFailure.COLLECTING -> "충전소 정보를 모으는 중이에요" to "서버가 아직 충전소 정보를 수집하지 않았어요.\n잠시 뒤 다시 시도해 주세요."
        ChargerFailure.NOT_READY -> "아직 쓸 수 없는 기능이에요" to "서버가 이 기능을 준비하지 않았어요."
        ChargerFailure.SERVER -> "서버 오류가 났어요" to "잠시 뒤 다시 시도해 주세요."
    }
    StatusPanel(eyebrow, title, body, PanelAction("다시 시도", onRetry), onClose?.let { PanelAction("주변 충전소", it) }, stacked)
}

/** The first number with a percent or unit in [sentence], in navy and bold. */
internal fun emphasizeNumber(sentence: String) = buildAnnotatedString {
    val match = Regex("""\d+(\.\d+)?%""").find(sentence)
    if (match == null) {
        append(sentence)
    } else {
        append(sentence.substring(0, match.range.first))
        withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(match.value) }
        append(sentence.substring(match.range.last + 1))
    }
}

/** 은/는, 이/가 after a Korean word. */
private fun josa(word: String, withFinal: String, withoutFinal: String): String {
    val last = word.lastOrNull() ?: return withoutFinal
    if (last !in '가'..'힣') return withoutFinal
    return if ((last - '가') % 28 != 0) withFinal else withoutFinal
}

private const val MAX_ROWS = 6
