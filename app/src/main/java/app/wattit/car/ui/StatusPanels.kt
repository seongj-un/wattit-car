package app.wattit.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.wattit.car.domain.PlanState

/** A button of a status panel. */
data class PanelAction(val label: String, val onClick: () -> Unit)

/** Small teal line above a panel's headline. */
@Composable
fun Eyebrow(value: String) {
    Text(value, style = text(16, FontWeight.SemiBold, Palette.TealText).copy(letterSpacing = 1.6.sp))
    Spacer(Modifier.height(14.dp))
}

/**
 * Status layout from the mock's state sheet: eyebrow, headline and note at the top, buttons at the
 * bottom of the panel (right below the note when the panels are stacked and there is no height to fill).
 * Each sentence of [body] is on its own line, because Android wraps Korean between any two syllables.
 */
@Composable
fun StatusPanel(
    eyebrow: String,
    title: String,
    body: String?,
    primary: PanelAction?,
    secondary: PanelAction? = null,
    stacked: Boolean,
) {
    Column(if (stacked) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().fillMaxHeight()) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Eyebrow(eyebrow)
            Text(title, style = text(30, FontWeight.Bold), modifier = Modifier.semantics { heading() })
            if (body != null) {
                Spacer(Modifier.height(14.dp))
                Text(body, style = text(20, color = Palette.Muted).copy(lineHeight = 31.sp))
            }
        }
        if (stacked) Spacer(Modifier.height(32.dp)) else Spacer(Modifier.weight(1f))
        if (primary != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PrimaryButton(primary, Modifier.weight(1f))
                if (secondary != null) SecondaryButton(secondary)
            }
        }
    }
}

@Composable
fun PrimaryButton(action: PanelAction, modifier: Modifier = Modifier) {
    Button(
        onClick = action.onClick,
        shape = RoundedCornerShape(6.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Palette.Navy, contentColor = Palette.Canvas),
        modifier = modifier.heightIn(min = 68.dp),
    ) {
        Text(action.label, style = text(22, FontWeight.SemiBold, Palette.Canvas))
    }
}

@Composable
fun SecondaryButton(action: PanelAction, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = action.onClick,
        shape = RoundedCornerShape(6.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Palette.Line),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = androidx.compose.ui.graphics.Color.White, contentColor = Palette.Ink),
        modifier = modifier.heightIn(min = 68.dp),
    ) {
        Text(action.label, style = text(22, FontWeight.SemiBold), modifier = Modifier.padding(horizontal = 12.dp))
    }
}

/** Grey bars in place of the numbers while the server computes; no placeholder numbers. */
@Composable
fun LoadingPanel(eyebrow: String, stacked: Boolean) {
    Column(
        (if (stacked) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().fillMaxHeight())
            .semantics { contentDescription = "계산하는 중" },
    ) {
        Eyebrow(eyebrow)
        SkeletonBar(0.8f, 34)
        Spacer(Modifier.height(20.dp))
        SkeletonBar(0.6f, 120)
        if (stacked) Spacer(Modifier.height(32.dp)) else Spacer(Modifier.weight(1f))
        SkeletonBar(1f, 22)
        Spacer(Modifier.height(14.dp))
        SkeletonBar(1f, 22)
        Spacer(Modifier.height(16.dp))
        Text("숫자는 서버 계산이 끝나면 보여요.", style = text(17, color = Palette.Muted))
    }
}

@Composable
private fun SkeletonBar(widthFraction: Float, heightDp: Int) {
    Box(
        Modifier
            .fillMaxWidth(widthFraction)
            .height(heightDp.dp)
            .background(Palette.Track, RoundedCornerShape(3.dp)),
    )
}

/** The plan panel's state screens (loading, server, vehicle). Returns false for states with a plan to show. */
@Composable
fun PlanStatus(plan: PlanState, onRetry: () -> Unit, onOpenSettings: () -> Unit, stacked: Boolean): Boolean {
    val retry = PanelAction("다시 시도", onRetry)
    val autoRetry = "화면을 연 동안만 자동으로 다시 시도해요.\n간격은 30초에서 시작해 점점 늘어나요."
    when (plan) {
        PlanState.Loading -> LoadingPanel("계산하는 중", stacked)
        PlanState.VehicleUnavailable -> StatusPanel(
            "차량 정보를 읽지 못했어요",
            "배터리 잔량을 읽지 못했어요.",
            "차량 에너지 정보 권한을 확인해 주세요.\n잔량 없이 계산하지 않습니다.",
            PanelAction("권한 확인", onOpenSettings),
            PanelAction("다시 읽기", onRetry),
            stacked,
        )
        PlanState.CapacityUnknown -> StatusPanel(
            "차량 정보를 읽지 못했어요",
            "배터리 용량을 읽지 못했어요.",
            "차량 정보 권한을 확인해 주세요.\n용량 없이 계산하지 않습니다.",
            PanelAction("권한 확인", onOpenSettings),
            PanelAction("다시 읽기", onRetry),
            stacked,
        )
        PlanState.Offline -> StatusPanel("서버에 닿지 않아요", "지금은 계산할 수 없어요.", autoRetry, retry, null, stacked)
        PlanState.ServerNotReady -> StatusPanel(
            "서버 준비 중이에요",
            "지금은 계산할 수 없어요.",
            "충전 계획 기능이 아직 서버에 올라가지 않았어요.\n화면을 연 동안 자동으로 다시 시도합니다.",
            retry,
            null,
            stacked,
        )
        is PlanState.Failed -> if (plan.code != null && plan.code >= 500) {
            StatusPanel("서버 오류가 났어요", "지금은 계산할 수 없어요.", autoRetry, retry, null, stacked)
        } else {
            StatusPanel(
                "계획을 받지 못했어요",
                "지금은 계산할 수 없어요.",
                plan.code?.let { "서버가 요청을 받지 않았어요(코드 $it)." } ?: "서버 응답을 읽지 못했어요.",
                retry,
                null,
                stacked,
            )
        }
        is PlanState.Refused -> StatusPanel("계획을 세우지 못했어요", "이 조건으로는 계산할 수 없어요.", plan.message, retry, null, stacked)
        else -> return false
    }
    return true
}
