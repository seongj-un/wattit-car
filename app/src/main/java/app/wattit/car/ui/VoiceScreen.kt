package app.wattit.car.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.wattit.car.car.NaviResult

/** What screen 10 can ask for. */
class VoiceActions(
    val onListen: () -> Unit,
    val onAccept: () -> Unit,
    val onClose: () -> Unit,
)

/** Screen 10: talking to Watt it. */
@Composable
fun VoiceScreen(ui: VoiceUi, actions: VoiceActions) {
    CompositionLocalProvider(LocalTopAction provides TopAction("끝내기", actions.onClose)) {
        TwoPanelScreen(TopNav.Title("와트잇에게 묻기"), emptyList(), left = { size ->
            Conversation(ui, actions, size)
        }, right = { size ->
            Actions(ui, actions, size)
        })
    }
}

@Composable
private fun ColumnScope.Conversation(ui: VoiceUi, actions: VoiceActions, size: PanelSize) {
    val inner = (size.leftWidth - 88.dp).value
    // Server answers run to two or three long sentences: smaller than the other headlines.
    val headline = (inner / 19f).coerceIn(22f, 28f).sp
    Eyebrow(
        when (ui.phase) {
            VoicePhase.LISTENING -> "듣는 중"
            VoicePhase.THINKING -> "와트잇이 계산하는 중"
            VoicePhase.SPEAKING -> "말하는 중"
            else -> "와트잇에게 묻기"
        },
    )
    val said = if (ui.phase == VoicePhase.LISTENING) ui.partial.ifBlank { null } else ui.heard
    said?.let {
        Text("\"$it\"", style = text(21, color = Palette.Muted), modifier = Modifier.padding(bottom = 14.dp))
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        when {
            ui.phase == VoicePhase.LISTENING && ui.answer == null ->
                Text("말씀해 주세요.", style = text(32, FontWeight.SemiBold).copy(fontSize = headline), modifier = Modifier.semantics { heading() })
            ui.answer != null -> AnswerText(ui.answer, headline)
        }
        ui.notice?.let { Text(it, style = text(19, FontWeight.SemiBold, Palette.Ink), modifier = Modifier.padding(top = 14.dp)) }
    }
    Push(size)
    PrimaryButton(
        PanelAction(if (ui.phase == VoicePhase.LISTENING) "듣는 중" else "다시 말하기", actions.onListen),
        Modifier.fillMaxWidth(),
    )
    HorizontalLine()
    Text(
        "차량 음성 인식으로 받은 글자만 서버로 보내요. 숫자는 서버가 계산한 값만 말합니다.",
        style = text(16, color = Palette.Muted),
        modifier = Modifier.padding(top = 14.dp),
    )
}

@Composable
private fun AnswerText(answer: String, size: androidx.compose.ui.unit.TextUnit) {
    // One sentence per line: Android wraps Korean between any two syllables.
    Text(
        emphasizeNumber(app.wattit.car.domain.BriefingText.sentences(answer).joinToString("\n")),
        style = text(32, FontWeight.SemiBold).copy(fontSize = size, lineHeight = size * 1.35f),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun ColumnScope.Actions(ui: VoiceUi, actions: VoiceActions, size: PanelSize) {
    val reservation = ui.reservation
    val place = ui.place
    when {
        reservation?.startHhmm != null && reservation.endHhmm != null -> {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("차 예약 충전에 넣을 값", style = text(22, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
                Text("운전자가 직접 넣어요", style = text(15, color = Palette.Faint))
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(56.dp)) {
                TimeBlock("시작", reservation.startHhmm)
                TimeBlock("종료", reservation.endHhmm)
            }
        }
        place != null -> {
            val guide = place.type == "navigate"
            Text(if (guide) "길 안내할 충전소" else "경유지로 넣을 충전소", style = text(22, FontWeight.SemiBold), modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(18.dp))
            Text(place.name.orEmpty(), style = text(30, FontWeight.Bold, Palette.Navy), maxLines = 2, overflow = TextOverflow.Ellipsis)
            place.address?.takeIf { it.isNotBlank() }?.let { Text(it, style = text(18, color = Palette.Muted), modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(22.dp))
            Text("\"응\"이라고 말하거나 아래 버튼을 눌러 주세요.", style = text(18, color = Palette.Muted))
            Spacer(Modifier.height(14.dp))
            PrimaryButton(PanelAction(if (guide) "길 안내" else "경유지로 추가", actions.onAccept), Modifier.fillMaxWidth())
        }
        else -> {
            Text("이렇게 물어보세요", style = text(22, FontWeight.SemiBold), modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(14.dp))
            listOf("집에 가서 언제 충전하면 돼?", "근처 빈 급속충전기 있어?", "지금 돈 새고 있어?", "가는 길에 충전할 데 있어?").forEach {
                Text("\"$it\"", style = text(19, color = Palette.Muted), modifier = Modifier.padding(vertical = 6.dp))
            }
        }
    }
    if (ui.navi == NaviResult.FAILED) {
        Text("내비에서 직접 검색해 주세요.", style = text(18, FontWeight.SemiBold), modifier = Modifier.padding(top = 12.dp))
    }
    Push(size, 24.dp)
    val earlier = ui.previous.dropLast(1).takeLast(3)
    if (earlier.isNotEmpty()) {
        Text("이전 대화", style = text(15, color = Palette.Faint), modifier = Modifier.padding(bottom = 6.dp))
        earlier.forEach { e ->
            HorizontalLine()
            Text(
                listOfNotNull(e.driver?.let { "\"$it\"" }, e.wattit).joinToString(" — "),
                style = text(17, color = Palette.Ink),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun TimeBlock(label: String, hhmm: String) {
    Column {
        Text(label, style = text(17, color = Palette.Muted))
        Text(hhmm, style = text(76, FontWeight.Bold, Palette.Navy))
    }
}
