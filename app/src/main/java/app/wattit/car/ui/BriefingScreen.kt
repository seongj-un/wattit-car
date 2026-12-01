package app.wattit.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.wattit.car.car.ReadingProgress
import app.wattit.car.domain.BriefingState
import app.wattit.car.domain.BriefingText
import app.wattit.car.domain.TariffText

private val Pad = 44.dp

/** Screen 04, the ignition briefing: the plan for tonight on the left, the sentences being read on the right. */
@Composable
fun BriefingScreen(ui: BriefingUi, onShowPlan: () -> Unit, onClose: () -> Unit) {
    val ready = ui.state as? BriefingState.Ready
    Box(Modifier.fillMaxSize().background(Palette.Frame).padding(14.dp).background(Palette.Canvas)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= WideLayoutMinWidth && maxWidth > maxHeight
            val leftWidth = if (wide) maxWidth * 0.48f else maxWidth
            // "22:00–03:19" is about 6.2 em wide; keep it on one line in the left panel.
            val bigSize = ((leftWidth - Pad * 2).value / 6.4f).coerceIn(56f, 104f).sp
            val headlineSize = ((leftWidth - Pad * 2).value / 15f).coerceIn(24f, 34f).sp
            Column(Modifier.fillMaxSize()) {
                TopBar(TopNav.Title("시동 브리핑"), ready?.let { briefingChips(it) } ?: emptyList(), compact = !wide)
                HorizontalLine()
                if (wide) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(0.48f).fillMaxHeight().padding(start = Pad, end = Pad, top = 50.dp, bottom = 40.dp)) {
                            Plan(ready, headlineSize, bigSize, stacked = false)
                        }
                        VerticalLine()
                        Column(Modifier.weight(0.52f).fillMaxHeight().padding(start = Pad, end = Pad, top = 44.dp, bottom = 40.dp)) {
                            Reading(ui, ready, onShowPlan, onClose, stacked = false)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Column(Modifier.fillMaxWidth().padding(start = Pad, end = Pad, top = 40.dp, bottom = 32.dp)) {
                            Plan(ready, headlineSize, bigSize, stacked = true)
                        }
                        HorizontalLine()
                        Column(Modifier.fillMaxWidth().padding(start = Pad, end = Pad, top = 36.dp, bottom = 32.dp)) {
                            Reading(ui, ready, onShowPlan, onClose, stacked = true)
                        }
                    }
                }
            }
        }
    }
}

private fun briefingChips(ready: BriefingState.Ready): List<TopChip> {
    val response = ready.response
    return buildList {
        add(TopChip("배터리", "${BriefingText.soc(response)}%"))
        add(TopChip("지금 요금", if (response.price.discounted) "할인 시간" else response.price.bandLabel))
        response.savings?.let { add(TopChip("이번 달 절약", TariffText.wonAmount(it.monthWon))) }
    }
}

@Composable
private fun ColumnScope.Plan(ready: BriefingState.Ready?, headlineSize: TextUnit, bigSize: TextUnit, stacked: Boolean) {
    if (ready == null) {
        LoadingPanel("시동 브리핑을 준비하는 중", stacked)
        return
    }
    val response = ready.response
    Eyebrow("출발 전에 한 번만 말씀드릴게요")
    val headline = BriefingText.headline(response)
    Text(
        buildAnnotatedString {
            append(headline.before)
            withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(headline.emphasis) }
            append(headline.after)
        },
        style = text(34, FontWeight.SemiBold).copy(fontSize = headlineSize, lineHeight = headlineSize * 1.3f),
        modifier = Modifier.semantics { heading() },
    )
    Text(
        BriefingText.bigValue(response),
        style = TextStyle(
            fontFamily = Pretendard,
            fontSize = bigSize,
            fontWeight = FontWeight.Bold,
            color = Palette.Navy,
            letterSpacing = (-0.04).em,
            lineHeight = bigSize * 1.1f,
        ),
        maxLines = 1,
        modifier = Modifier.padding(top = 18.dp),
    )
    Text(BriefingText.subLine(response, ready.today), style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 12.dp))
    if (stacked) Spacer(Modifier.height(32.dp)) else Spacer(Modifier.weight(1f))
    val (now, later) = BriefingText.priceNow(response)
    HorizontalLine()
    Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("지금 요금", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(
            buildAnnotatedString {
                append(now)
                if (later != null) {
                    withStyle(SpanStyle(color = Palette.Muted, fontSize = 19.sp, fontWeight = FontWeight.Normal)) { append("  →  ") }
                    append(later)
                }
            },
            style = text(26, FontWeight.SemiBold),
        )
    }
    BriefingText.savingsWon(response)?.let { won ->
        HorizontalLine()
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("예약하면 아끼는 돈", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
            Text(TariffText.wonAmount(won), style = text(34, FontWeight.Bold, Palette.Navy))
        }
    }
}

@Composable
private fun ColumnScope.Reading(ui: BriefingUi, ready: BriefingState.Ready?, onShowPlan: () -> Unit, onClose: () -> Unit, stacked: Boolean) {
    val reading = ui.reading
    val current = (reading as? ReadingProgress.Reading)?.index
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (ready != null) {
            Meter(active = current != null)
            Text(
                when (reading) {
                    is ReadingProgress.Reading -> "읽는 중"
                    ReadingProgress.Unavailable -> "음성을 낼 수 없어요"
                    else -> "다 읽었어요"
                },
                style = text(21, FontWeight.SemiBold),
                modifier = Modifier.padding(start = 14.dp).weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (ready != null && ui.closesWhenDriving) {
            Text("운전을 시작하면 10초 뒤 닫혀요", style = text(15, color = Palette.Faint))
        }
    }
    if (ready != null) {
        Column(Modifier.padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ready.sentences.forEachIndexed { i, sentence ->
                val color = if (current == null || i == current) Palette.Ink else Palette.Faint
                Text(
                    sentence,
                    style = text(24, if (i == current) FontWeight.Medium else FontWeight.Normal, color).copy(lineHeight = 36.sp),
                    modifier = Modifier.semantics { if (i == current) stateDescription = "읽는 중" },
                )
            }
        }
    }
    if (stacked) Spacer(Modifier.height(32.dp)) else Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (ready != null) {
            val label = if (ready.response.tonight.reservation != null) "예약 값 보기" else "충전 계획 보기"
            PrimaryButton(PanelAction(label, onShowPlan), Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        SecondaryButton(PanelAction("닫기", onClose))
    }
}

/** Four short bars beside "읽는 중", as in the mock; static, so nothing moves on screen while driving. */
@Composable
private fun Meter(active: Boolean) {
    val color = if (active) Palette.Teal else Palette.BandOther
    Row(
        Modifier.height(24.dp).clearAndSetSemantics { contentDescription = "" },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        listOf(10, 18, 22, 13).forEach { h -> Box(Modifier.width(5.dp).height(h.dp).background(color)) }
    }
}
