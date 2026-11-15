package app.wattit.car.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime

/** What screen 11 can ask for. */
class DepartureActions(
    val onUse: (LocalTime) -> Unit,
    val onPick: (LocalTime) -> Unit,
    val onStep: (Long) -> Unit,
    val onRetry: () -> Unit,
    val onClose: () -> Unit,
)

/** Screen 11: tomorrow's usual departure (`GET /api/car/departures/suggest`) and a 10-minute picker. */
@Composable
fun DepartureScreen(state: DepartureState, actions: DepartureActions) {
    val ready = state as? DepartureState.Ready
    val chips = buildList {
        ready?.suggestion?.takeIf { it.basisCount > 0 }?.let {
            add(TopChip("기준", "${if (it.dayType == "weekday") "평일" else "주말·공휴일"} 기록 ${it.basisCount}번"))
        }
    }
    TwoPanelScreen(TopNav.Title("내일 출발"), chips, left = { size ->
        when (state) {
            DepartureState.Hidden, DepartureState.Loading -> LoadingPanel("평소 출발 시각을 찾는 중", size.stacked)
            is DepartureState.Failed -> TokenFailurePanel(state.failure, "내일 출발", actions.onRetry, size.stacked, actions.onClose)
            is DepartureState.Ready -> Suggested(state, actions, size)
        }
    }, right = { _ ->
        if (ready != null) Picker(ready, actions)
    })
}

@Composable
private fun ColumnScope.Suggested(state: DepartureState.Ready, actions: DepartureActions, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    val headline = (inner / 15.5f).coerceIn(23f, 32f).sp
    val big = (inner / 2.6f).coerceIn(80f, 190f).sp
    val suggested = state.suggested?.toLocalTime()
    Eyebrow(if (suggested != null) "평소 출발 시각을 기억했습니다" else "아직 출발 기록이 적어요")
    Text(
        emphasizeTime(state.suggestion.speech),
        style = text(32, FontWeight.SemiBold).copy(fontSize = headline, lineHeight = headline * 1.3f),
        modifier = Modifier.semantics { heading() },
    )
    BigNumber(hhmm(suggested ?: state.picked), big)
    Text(
        if (suggested != null) "이 시각에 맞춰 오늘 밤 충전을 계산해요" else "출발 시각을 고르면 그 시각에 맞춰 계산해요",
        style = text(19, color = Palette.Muted),
        modifier = Modifier.padding(top = 6.dp),
    )
    Push(size)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (suggested != null) {
            PrimaryButton(PanelAction("네, ${clockWords(suggested)}", { actions.onUse(suggested) }), Modifier.weight(1f))
            SecondaryButton(PanelAction("닫기", actions.onClose), Modifier.weight(1f))
        } else {
            SecondaryButton(PanelAction("닫기", actions.onClose), Modifier.weight(1f))
        }
    }
}

@Composable
private fun ColumnScope.Picker(state: DepartureState.Ready, actions: DepartureActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("다른 시각 고르기", style = text(22, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        Text("10분 단위", style = text(15, color = Palette.Faint))
    }
    Spacer(Modifier.height(26.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SecondaryButton(PanelAction("−10분", { actions.onStep(-10) }), Modifier.semantics { contentDescription = "10분 앞당기기" })
        Text(
            hhmm(state.picked),
            style = text(64, FontWeight.Bold, Palette.Navy),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        SecondaryButton(PanelAction("+10분", { actions.onStep(10) }), Modifier.semantics { contentDescription = "10분 늦추기" })
    }
    Spacer(Modifier.height(22.dp))
    val center = state.suggested?.toLocalTime() ?: DepartureController.DEFAULT
    val presets = listOf(-60L, -30L, 0L, 30L, 60L).map { center.plusMinutes(it) }
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        presets.forEach { time ->
            val on = time == state.picked
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 60.dp)
                    .background(Color.White, RoundedCornerShape(6.dp))
                    .border(if (on) 2.dp else 1.5.dp, if (on) Palette.Navy else Palette.Line, RoundedCornerShape(6.dp))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { actions.onPick(time) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(hhmm(time), style = text(20, FontWeight.SemiBold, if (on) Palette.Navy else Palette.Ink))
            }
        }
    }
    Spacer(Modifier.height(32.dp))
    PrimaryButton(PanelAction("${hhmm(state.picked)} 출발로 계산", { actions.onUse(state.picked) }), Modifier.fillMaxWidth())
}

private fun hhmm(time: LocalTime) = "%02d:%02d".format(time.hour, time.minute)

/** "7시 30분" for the button (the period word is in the headline). */
private fun clockWords(time: LocalTime): String {
    val hour = if (time.hour % 12 == 0) 12 else time.hour % 12
    return if (time.minute == 0) "${hour}시" else "${hour}시 ${time.minute}분"
}

/** The time in the server's question ("오전 7시 30분") in navy and bold. */
private fun emphasizeTime(sentence: String) = buildAnnotatedString {
    val match = Regex("""(새벽|오전|낮|오후|저녁|밤) \d{1,2}시( \d{1,2}분)?""").find(sentence)
    if (match == null) {
        append(sentence)
    } else {
        append(sentence.substring(0, match.range.first))
        withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(match.value) }
        append(sentence.substring(match.range.last + 1))
    }
}
