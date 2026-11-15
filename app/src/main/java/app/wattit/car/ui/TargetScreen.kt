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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.wattit.car.domain.TargetState
import app.wattit.car.domain.TargetText

/** Distances the driver can pick when the navigation has no route. Null is "모름". */
val TripChoices: List<Pair<Double?, String>> = listOf(null to "모름", 50.0 to "50km", 100.0 to "100km", 200.0 to "200km", 300.0 to "300km", 500.0 to "500km")

/** Screen 03: how far to charge for the next trip. */
@Composable
fun TargetScreen(
    state: TargetState,
    nav: TopNav,
    onPickDistance: (Double?) -> Unit,
    onUseTarget: (Int) -> Unit,
    onUsual: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val ready = state as? TargetState.Ready
    TwoPanelScreen(nav, ready?.let(::targetChips) ?: emptyList(), left = { size ->
        when (state) {
            is TargetState.Ready -> TargetResult(state, size)
            TargetState.NoCar -> StatusPanel("차량 정보를 읽지 못했어요", "배터리 용량을 읽지 못했어요.", "용량 없이 계산하지 않습니다.", PanelAction("다시 읽기", onRetry), PanelAction("닫기", onClose), size.stacked)
            is TargetState.Failed -> StatusPanel(
                if (state.offline) "서버에 닿지 않아요" else "서버 오류가 났어요",
                "지금은 계산할 수 없어요.",
                "잠시 뒤 다시 시도해 주세요.",
                PanelAction("다시 시도", onRetry),
                PanelAction("닫기", onClose),
                size.stacked,
            )
            else -> LoadingPanel("목표 충전량을 계산하는 중", size.stacked)
        }
    }, right = { size ->
        if (ready != null) Gauge(ready, size, onPickDistance, onUseTarget, onUsual, onClose)
    })
}

private fun targetChips(state: TargetState.Ready) = buildList {
    state.socNow?.let { add(TopChip("배터리", "$it%")) }
    add(TopChip("평균 전비", state.efficiency?.let { "%.1fkm/kWh".format(java.util.Locale.ROOT, it) } ?: "모름"))
    add(TopChip("다음 이동", state.tripKm?.let(TargetText::km) ?: "모름"))
}

@Composable
private fun ColumnScope.TargetResult(state: TargetState.Ready, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    val headline = (inner / 15.5f).coerceIn(23f, 32f).sp
    val big = (inner / 2.6f).coerceIn(80f, 190f).sp
    Eyebrow("몇 %까지 채울지도 정했습니다")
    val h = TargetText.headline(state)
    Text(
        buildAnnotatedString {
            append(h.before)
            withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(h.emphasis) }
            append(h.after)
        },
        style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
        modifier = Modifier.semantics { heading() },
    )
    Text(
        "${state.response.socTarget}%",
        style = TextStyle(fontFamily = Pretendard, fontSize = big, fontWeight = FontWeight.Bold, color = Palette.Navy, letterSpacing = (-0.04).em, lineHeight = big * 1.05f),
        maxLines = 1,
        modifier = Modifier.padding(top = 10.dp),
    )
    Text(TargetText.subLine(state), style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 6.dp))
    Push(size)
    TargetText.needed(state)?.let { needed ->
        HorizontalLine()
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("가는 데 드는 양", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
            Text(needed, style = text(34, FontWeight.SemiBold))
        }
    }
    HorizontalLine()
    Text(
        "차 설정의 충전 한도를 ${state.response.socTarget}%로 바꾸고,\n충전 계획은 이 목표로 다시 계산해요.",
        style = text(19, color = Palette.Muted),
        modifier = Modifier.padding(top = 16.dp),
    )
}

@Composable
private fun ColumnScope.Gauge(
    state: TargetState.Ready,
    size: PanelSize,
    onPickDistance: (Double?) -> Unit,
    onUseTarget: (Int) -> Unit,
    onUsual: () -> Unit,
    onClose: () -> Unit,
) {
    val target = state.response.socTarget
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("배터리", style = text(21, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        Text("충전 후 평균 전비 기준", style = text(15, color = Palette.Faint))
    }
    Spacer(Modifier.height(30.dp))
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(110.dp).semantics {
            contentDescription = "지금 ${state.socNow?.let { "$it%" } ?: "모름"}, 평소 ${state.usualTarget}%, 목표 $target%"
        },
    ) {
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(48.dp).background(Palette.TealFill))
        state.socNow?.let { soc -> Box(Modifier.width(w * (soc / 100f)).height(48.dp).background(Palette.Navy)) }
        state.socNow?.let { soc -> Marker(w * (soc / 100f), "$soc%", "지금", Palette.Ink, Palette.Ink) }
        Marker(w * (state.usualTarget / 100f), "${state.usualTarget}%", "평소", Palette.BandOther, Palette.Muted)
        Marker(w * (target / 100f), "$target%", "목표", Palette.Teal, Palette.TealText)
    }
    Spacer(Modifier.height(28.dp))
    Text(
        if (state.tripFromNavi) "다음 이동 거리 · 내비 목적지까지 ${state.tripKm?.let(TargetText::km)}" else "다음 이동 거리",
        style = text(19, color = Palette.Muted),
    )
    Spacer(Modifier.height(10.dp))
    Segmented(TripChoices, if (state.tripFromNavi) -1.0 else state.tripKm, onPickDistance)
    Push(size)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PrimaryButton(PanelAction("$target%로 충전 계획 다시 계산", { onUseTarget(target) }), Modifier.weight(1f))
        if (target != state.usualTarget) {
            SecondaryButton(PanelAction("평소대로 ${state.usualTarget}%", onUsual))
        } else {
            SecondaryButton(PanelAction("닫기", onClose))
        }
    }
}

@Composable
private fun Marker(x: androidx.compose.ui.unit.Dp, value: String, label: String, line: Color, textColor: Color) {
    Box(Modifier.offset(x = x - 1.dp, y = (-8).dp).width(2.dp).height(64.dp).background(line))
    Column(Modifier.offset(x = (x - 30.dp).coerceAtLeast(0.dp), y = 60.dp).width(60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = text(22, FontWeight.Bold, textColor))
        Text(label, style = text(15, color = Palette.Muted))
    }
}
