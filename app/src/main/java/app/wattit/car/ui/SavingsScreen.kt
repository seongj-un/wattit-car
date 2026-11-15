package app.wattit.car.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.wattit.car.domain.BriefingText
import app.wattit.car.domain.TariffText
import java.time.YearMonth

/** What screen 09 can ask for. */
class SavingsActions(
    val onMonth: (YearMonth) -> Unit,
    val onPrevious: () -> Unit,
    val onFollowing: () -> Unit,
    val onRetry: () -> Unit,
)

/** Screen 09: confirmed savings for a month and the year, all from `GET /api/car/savings/summary`. */
@Composable
fun SavingsScreen(state: SavingsState, thisMonth: YearMonth, nav: TopNav, actions: SavingsActions) {
    val ready = state as? SavingsState.Ready
    val chips = buildList {
        val month = (state as? SavingsState.Ready)?.month ?: (state as? SavingsState.Failed)?.month
        month?.let { add(TopChip("기간", "${it.year}년 ${it.monthValue}월")) }
        ready?.let { add(TopChip("따른 추천", "${if (it.month == thisMonth) "이번 달" else "${it.month.monthValue}월"} ${it.summary.monthCount}번")) }
    }
    TwoPanelScreen(nav, chips, left = { size ->
        when (state) {
            SavingsState.Loading -> LoadingPanel("절약 기록을 불러오는 중", size.stacked)
            is SavingsState.Failed -> TokenFailurePanel(state.failure, "절약 리포트", actions.onRetry, size.stacked)
            is SavingsState.Ready -> SavingsSummaryPanel(state, thisMonth, size)
        }
    }, right = { _ ->
        if (ready != null) MonthlyChart(ready, thisMonth, actions)
    })
}

@Composable
private fun ColumnScope.SavingsSummaryPanel(state: SavingsState.Ready, thisMonth: YearMonth, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    val headline = (inner / 15.5f).coerceIn(23f, 32f).sp
    val big = (inner / 3.3f).coerceIn(72f, 150f).sp
    val s = state.summary
    val monthWord = if (state.month == thisMonth) "이번 달" else "${state.month.monthValue}월"
    Eyebrow("와트잇 추천대로 충전해서")
    if (s.monthWon > 0) {
        Text(
            buildAnnotatedString {
                append("$monthWord ")
                withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(TariffText.wonAmount(s.monthWon)) }
                append(" 아꼈어요.")
            },
            style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
            modifier = Modifier.semantics { heading() },
        )
    } else {
        // No saving that month: the server's own first sentence ("3월에는 아낀 기록이 없어요.").
        Text(
            BriefingText.sentences(s.speech).firstOrNull().orEmpty(),
            style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
            modifier = Modifier.semantics { heading() },
        )
    }
    BigNumber(TariffText.wonAmount(s.monthWon), big)
    Text("${s.year}년 ${TariffText.wonAmount(s.yearWon)}", style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 6.dp))
    Push(size)
    Text("지금까지 아낀 곳", style = text(16, FontWeight.SemiBold, Palette.TealText), modifier = Modifier.padding(bottom = 4.dp))
    HorizontalLine()
    CauseRow("충전 시간 바꿔서", s.byCause.timeWon)
    HorizontalLine()
    CauseRow("결제 방식 바꿔서", s.byCause.paymentWon)
    HorizontalLine()
    Text(s.note, style = text(16, color = Palette.Muted), modifier = Modifier.padding(top = 14.dp))
}

@Composable
private fun CauseRow(label: String, won: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(TariffText.wonAmount(won), style = text(32, FontWeight.SemiBold, Palette.TealText))
    }
}

@Composable
private fun ColumnScope.MonthlyChart(state: SavingsState.Ready, thisMonth: YearMonth, actions: SavingsActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("월별 절약", style = text(22, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        Text("₩ · ${state.month.year}년", style = text(15, color = Palette.Faint))
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SecondaryButton(PanelAction("이전 달", actions.onPrevious))
        if (state.month.isBefore(thisMonth)) SecondaryButton(PanelAction("다음 달", actions.onFollowing))
    }
    Spacer(Modifier.height(18.dp))
    val known = state.monthsWon.values.filterNotNull()
    val top = niceCeiling(known.maxOrNull() ?: 0)
    BoxWithConstraints(Modifier.fillMaxWidth().height(300.dp)) {
        val chartHeight = maxHeight - 34.dp
        // Bars on the left, the grid amounts in a gutter of their own so a bar's label never covers them.
        val plotWidth = maxWidth - 72.dp
        val slot = plotWidth / 12
        // Two grid lines at round amounts: layout only, the bars are the server's month_won.
        Canvas(Modifier.width(plotWidth).height(chartHeight)) {
            listOf(0.5f, 1f).forEach { f ->
                val y = size.height * (1 - f)
                drawLine(Palette.Line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
            drawLine(Palette.BandOther, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        }
        if (top > 0) {
            Text(TariffText.wonAmount(top), style = text(13, color = Palette.Faint), modifier = Modifier.offset(y = 2.dp).align(Alignment.TopEnd))
            Text(TariffText.wonAmount(top / 2), style = text(13, color = Palette.Faint), modifier = Modifier.offset(y = chartHeight / 2 + 2.dp).align(Alignment.TopEnd))
        }
        // The selected month's amount above its bar, outside the month's slot so it is never cut.
        state.monthsWon[state.month.monthValue]?.takeIf { it > 0 && top > 0 }?.let { won ->
            val barHeight = chartHeight * (won.toFloat() / top)
            val labelWidth = 96.dp
            Text(
                TariffText.wonAmount(won),
                style = text(15, FontWeight.Bold, Palette.Navy),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .width(labelWidth)
                    .offset(
                        x = (slot * (state.month.monthValue - 1) + slot / 2 - labelWidth / 2).coerceIn(0.dp, plotWidth - labelWidth),
                        y = chartHeight - barHeight - 24.dp,
                    ),
            )
        }
        for (m in 1..12) {
            val selected = m == state.month.monthValue
            val asked = state.monthsWon.containsKey(m)
            val won = state.monthsWon[m]
            val x = slot * (m - 1)
            val clickable = asked && YearMonth.of(state.month.year, m) != state.month
            Box(
                Modifier
                    .offset(x = x)
                    .width(slot)
                    .height(maxHeight)
                    .then(
                        if (clickable) Modifier.selectable(selected = selected, role = Role.Tab, onClick = { actions.onMonth(YearMonth.of(state.month.year, m)) }) else Modifier,
                    )
                    .semantics { contentDescription = "${m}월 " + (won?.let(TariffText::wonAmount) ?: if (asked) "불러오지 못함" else "아직 없음") },
            ) {
                if (won != null && won > 0 && top > 0) {
                    val barHeight = chartHeight * (won.toFloat() / top)
                    Canvas(Modifier.width(slot).height(chartHeight)) {
                        val w = size.width * 0.56f
                        val h = barHeight.toPx()
                        drawRect(if (selected) Palette.Navy else Palette.TealFill, Offset((size.width - w) / 2, size.height - h), Size(w, h))
                    }
                }
                Text(
                    "${m}월",
                    style = text(15, if (selected) FontWeight.Bold else FontWeight.Normal, if (selected) Palette.Ink else Palette.Muted),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(slot).align(Alignment.BottomCenter),
                )
            }
        }
    }
    Spacer(Modifier.height(18.dp))
    HorizontalLine()
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${state.summary.year}년 합계", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(TariffText.wonAmount(state.summary.yearWon), style = text(36, FontWeight.Bold, Palette.Navy))
    }
}

/** 1, 2 or 5 times a power of ten at or above [value]: the chart's top line. */
internal fun niceCeiling(value: Int): Int {
    if (value <= 0) return 0
    var step = 1
    while (true) {
        for (m in intArrayOf(1, 2, 5)) if (step * m >= value) return step * m
        step *= 10
    }
}

/** Failure of a screen that needs the device token. */
@Composable
internal fun TokenFailurePanel(failure: TokenFailure, eyebrow: String, onRetry: () -> Unit, stacked: Boolean, onClose: (() -> Unit)? = null) {
    val (title, body) = when (failure) {
        TokenFailure.NO_TOKEN -> "기기를 아직 등록하지 못했어요" to "기록은 기기마다 따로 쌓여요.\n인터넷에 연결되면 다시 시도해 주세요."
        TokenFailure.OFFLINE -> "서버에 닿지 않아요" to "인터넷 연결을 확인하고 다시 시도해 주세요."
        TokenFailure.SERVER -> "서버 오류가 났어요" to "잠시 뒤 다시 시도해 주세요."
    }
    StatusPanel(eyebrow, title, body, PanelAction("다시 시도", onRetry), onClose?.let { PanelAction("닫기", it) }, stacked)
}
