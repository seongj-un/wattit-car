package app.wattit.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.LeakCheckResponse
import app.wattit.car.domain.KST
import app.wattit.car.domain.KoreanTime
import app.wattit.car.domain.LeakInput
import app.wattit.car.domain.LeakState
import app.wattit.car.domain.LeakText
import app.wattit.car.domain.TariffState
import app.wattit.car.domain.TariffText
import java.time.ZonedDateTime

/** What the leak screens need besides the check itself. */
data class LeakContext(val setup: ChargingSetup, val tariff: TariffState, val now: ZonedDateTime?)

/** Screens 05 and 06 and the question before them. */
@Composable
fun LeakScreen(
    state: LeakState,
    context: LeakContext,
    onCheck: (LeakInput) -> Unit,
    onRetry: () -> Unit,
    onShowPlan: () -> Unit,
    onClose: () -> Unit,
    onRetryTariff: () -> Unit = {},
) {
    val title = TopNav.Title("돈이 새고 있어요")
    when (state) {
        LeakState.Hidden -> Unit
        is LeakState.Asking -> TwoPanelScreen(TopNav.Title("충전 확인"), emptyList(), left = { size -> AskForm(state.input, onCheck, onClose, size) }, right = { WhyAsk() })
        is LeakState.Loading -> TwoPanelScreen(TopNav.Title("충전 확인"), emptyList(), left = { size -> LoadingPanel("새는 돈을 계산하는 중", size.stacked) }, right = { CloseOnly(onClose) })
        LeakState.Full -> TwoPanelScreen(TopNav.Title("충전 확인"), emptyList(), left = { size ->
            StatusPanel("충전 확인", "배터리가 가득 찼어요.", "더 충전하지 않아도 돼요.", PanelAction("닫기", onClose), null, size.stacked)
        }, right = {})
        LeakState.NoCar -> TwoPanelScreen(TopNav.Title("충전 확인"), emptyList(), left = { size ->
            StatusPanel("차량 정보를 읽지 못했어요", "배터리 잔량을 읽지 못했어요.", "잔량 없이 계산하지 않습니다.", PanelAction("닫기", onClose), null, size.stacked)
        }, right = {})
        is LeakState.Failed -> TwoPanelScreen(TopNav.Title("충전 확인"), emptyList(), left = { size ->
            StatusPanel(
                if (state.offline) "서버에 닿지 않아요" else "서버 오류가 났어요",
                "지금은 계산할 수 없어요.",
                "잠시 뒤 다시 시도해 주세요.",
                PanelAction("다시 시도", onRetry),
                PanelAction("닫기", onClose),
                size.stacked,
            )
        }, right = {})
        is LeakState.Result -> {
            val response = state.response
            when {
                !response.leaking -> TwoPanelScreen(TopNav.Title("충전 확인"), resultChips(state.input, context), left = { size ->
                    StatusPanel("충전 확인", response.speech, null, PanelAction("닫기", onClose), null, size.stacked)
                }, right = {})
                response.cause == "payment" -> TwoPanelScreen(title, resultChips(state.input, context), left = { size ->
                    PublicLeak(state.input, response, size, onClose)
                }, right = { size -> PriceBars(state.input, response, size) })
                else -> TwoPanelScreen(title, resultChips(state.input, context), padRight = false, left = { size ->
                    HomeLeak(response, context, size, onShowPlan, onClose)
                }, right = { size ->
                    val footer = nowPrice(context)
                    val chart = if (size.stacked) Modifier.fillMaxWidth().height(560.dp) else Modifier.fillMaxWidth().fillMaxHeight()
                    TariffPanel(context.tariff, response.reservation, footer, context.now, onRetryTariff, chart)
                })
            }
        }
    }
}

private fun resultChips(input: LeakInput, context: LeakContext): List<TopChip> =
    if (input.place == "public") {
        listOf(TopChip("충전 중", "공공 ${LeakText.speedLabel(input.chargerSpeed)}"), TopChip("결제", LeakText.paymentLabel(input.payment)))
    } else {
        buildList {
            add(TopChip("충전 중", "집 완속 ${TariffText.kw(context.setup.chargerKw)}"))
            nowBand(context)?.let { (hour, band) -> add(TopChip("지금", "%02d:00 %s".format(hour, band))) }
        }
    }

/** The current hour's band from the server's timeline, or null before it arrives. */
private fun nowBand(context: LeakContext): Pair<Int, String>? {
    val now = context.now?.withZoneSameInstant(KST) ?: return null
    val tariff = context.tariff as? TariffState.Ready ?: return null
    val day = tariff.days.firstOrNull { it.day == now.toLocalDate().toString() } ?: return null
    val hour = day.hours.firstOrNull { it.hour == now.hour } ?: return null
    return now.hour to LeakText.bandLabel(hour.band)
}

private fun nowPrice(context: LeakContext): TariffFooter {
    val now = context.now?.withZoneSameInstant(KST)
    val tariff = context.tariff as? TariffState.Ready
    val hour = if (now != null && tariff != null) {
        tariff.days.firstOrNull { it.day == now.toLocalDate().toString() }?.hours?.firstOrNull { it.hour == now.hour }
    } else {
        null
    }
    return TariffFooter(
        "지금 단가" + (hour?.let { " · " + LeakText.bandLabel(it.band) } ?: ""),
        hour?.let { TariffText.won(it.pricePerKwh) } ?: "-",
        Palette.Navy,
        34,
    )
}

@Composable
private fun ColumnScope.AskForm(initial: LeakInput, onCheck: (LeakInput) -> Unit, onClose: () -> Unit, size: PanelSize) {
    var place by remember { mutableStateOf(initial.place) }
    var payment by remember { mutableStateOf(initial.payment) }
    var speed by remember { mutableStateOf(initial.chargerSpeed) }
    val input = LeakInput(place, payment.takeIf { place == "public" }, speed.takeIf { place == "public" })
    Column {
        Eyebrow("충전 중이라면 확인해 드릴게요")
        Text("어디서 충전하고 있나요?", style = text(30, FontWeight.Bold), modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(24.dp))
        Segmented(listOf("home" to "집·회사", "public" to "공공 충전기"), place, { place = it })
        if (place == "public") {
            Spacer(Modifier.height(28.dp))
            Text("결제 방식", style = text(19, color = Palette.Muted))
            Spacer(Modifier.height(10.dp))
            Segmented(listOf("member" to "회원가", "roaming" to "로밍가", "nonmember" to "비회원가"), payment, { payment = it })
            Spacer(Modifier.height(22.dp))
            Text("충전기", style = text(19, color = Palette.Muted))
            Spacer(Modifier.height(10.dp))
            Segmented(listOf("slow" to "완속", "fast" to "급속"), speed, { speed = it })
        }
    }
    Push(size)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (input.complete) {
            PrimaryButton(PanelAction("확인", { onCheck(input) }), Modifier.weight(1f))
        } else {
            Text("결제 방식과 충전기를 골라 주세요.", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f).align(Alignment.CenterVertically))
        }
        SecondaryButton(PanelAction("닫기", onClose))
    }
}

@Composable
private fun ColumnScope.WhyAsk() {
    Text("무엇을 보나요", style = text(21, FontWeight.SemiBold), modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(18.dp))
    Text(
        "집·회사에서는 충전 시간대를 봐요.\n지금 충전하는 것과 밤에 예약하는 것의 요금 차이를 알려 드려요.",
        style = text(20, color = Palette.Muted).copy(lineHeight = 31.sp),
    )
    Spacer(Modifier.height(18.dp))
    Text(
        "공공 충전기에서는 결제 방식을 봐요.\n회원가와의 차이를 사업자 평균 단가로 추정해요.",
        style = text(20, color = Palette.Muted).copy(lineHeight = 31.sp),
    )
}

@Composable
private fun ColumnScope.CloseOnly(onClose: () -> Unit) {
    Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SecondaryButton(PanelAction("닫기", onClose)) }
}

@Composable
private fun LeadHeadline(before: String, emphasis: String, after: String, size: TextUnit) {
    Text(
        buildAnnotatedString {
            append(before)
            withStyle(SpanStyle(color = Palette.Navy, fontWeight = FontWeight.Bold)) { append(emphasis) }
            append(after)
        },
        style = text(32, FontWeight.SemiBold).copy(fontSize = size, lineHeight = size * 1.3f),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun BigWon(value: String, size: TextUnit) {
    Text(
        value,
        style = TextStyle(fontFamily = Pretendard, fontSize = size, fontWeight = FontWeight.Bold, color = Palette.Navy, letterSpacing = (-0.04).em, lineHeight = size * 1.1f),
        maxLines = 1,
        modifier = Modifier.padding(top = 14.dp),
    )
}

private fun sizes(size: PanelSize): Pair<TextUnit, TextUnit> {
    val inner = (size.leftWidth - 88.dp).value
    return (inner / 15.5f).coerceIn(23f, 32f).sp to (inner / 3.6f).coerceIn(72f, 150f).sp
}

@Composable
private fun ColumnScope.HomeLeak(response: LeakCheckResponse, context: LeakContext, size: PanelSize, onShowPlan: () -> Unit, onClose: () -> Unit) {
    val (headline, big) = sizes(size)
    val won = TariffText.wonAmount(response.leakWon)
    val reservation = response.reservation
    Eyebrow("시간대 때문에 새는 돈")
    if (reservation != null) {
        LeadHeadline("지금 멈추고 ${KoreanTime.spoken(reservation.startHhmm)}부터 충전하면\n", won, " 아껴요.", headline)
    } else {
        LeadHeadline("지금 충전하면\n", won, " 더 나와요.", headline)
    }
    BigWon(won, big)
    response.plan?.let {
        Text("예약 충전 요금 ${TariffText.wonAmount(it.costWon)}", style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 10.dp))
    }
    Push(size)
    if (reservation != null) {
        HorizontalLine()
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("예약 충전", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
            Text("${reservation.startHhmm}–${reservation.endHhmm}", style = text(34, FontWeight.SemiBold, Palette.TealText))
        }
        HorizontalLine()
        Text(
            "지금 충전을 멈추고 차 예약충전을\n${reservation.startHhmm} 시작, ${reservation.endHhmm} 종료로 설정하세요.",
            style = text(19, color = Palette.Muted),
            modifier = Modifier.padding(top = 16.dp, bottom = 18.dp),
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PrimaryButton(PanelAction("예약 값 보기", onShowPlan), Modifier.weight(1f))
        SecondaryButton(PanelAction("그냥 충전", onClose))
    }
}

@Composable
private fun ColumnScope.PublicLeak(input: LeakInput, response: LeakCheckResponse, size: PanelSize, onClose: () -> Unit) {
    val (headline, big) = sizes(size)
    val won = TariffText.wonAmount(response.leakWon)
    Eyebrow("결제 방식 때문에 새는 돈")
    LeadHeadline("${LeakText.paymentLabel(input.payment)}라 이번 충전이\n", won, " 더 나와요.", headline)
    BigWon(won, big)
    Text("이번 충전 ${LeakText.energy(response.energyKwh)} 기준", style = text(19, color = Palette.Muted), modifier = Modifier.padding(top = 10.dp))
    Push(size)
    HorizontalLine()
    Text(
        "이 충전소 사업자 회원으로 결제하면 아낄 수 있어요.\n사업자 평균 기준 추정이에요.",
        style = text(19, color = Palette.Muted),
        modifier = Modifier.padding(top = 16.dp, bottom = 18.dp),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SecondaryButton(PanelAction("닫기", onClose)) }
}

/** kWh prices now and at the member price, as bars on one scale (the bar lengths are drawing, not numbers). */
@Composable
private fun ColumnScope.PriceBars(input: LeakInput, response: LeakCheckResponse, size: PanelSize) {
    val now = response.unitPriceNow
    val member = response.unitPriceMember
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("kWh당 요금", style = text(21, FontWeight.SemiBold), modifier = Modifier.weight(1f).semantics { heading() })
        Text("사업자 평균 · 원/kWh", style = text(15, color = Palette.Faint))
    }
    if (now == null || member == null) return
    val top = maxOf(now, member).takeIf { it > 0 } ?: return
    Spacer(Modifier.height(36.dp))
    PriceBar("지금 · ${LeakText.paymentLabel(input.payment)}", now, (now / top).toFloat(), Palette.BandOther, Palette.Ink)
    Spacer(Modifier.height(36.dp))
    PriceBar("회원가", member, (member / top).toFloat(), Palette.Teal, Palette.TealText)
    Push(size)
    HorizontalLine()
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("이번 충전", style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(LeakText.energy(response.energyKwh), style = text(30, FontWeight.Bold, Palette.Navy))
    }
}

@Composable
private fun PriceBar(label: String, price: Double, fraction: Float, bar: androidx.compose.ui.graphics.Color, valueColor: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Text(label, style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(TariffText.won(price), style = text(32, FontWeight.Bold, valueColor))
    }
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(44.dp).background(Palette.Track, RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(44.dp).background(bar, RoundedCornerShape(2.dp)))
    }
}
