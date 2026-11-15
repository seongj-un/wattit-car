package app.wattit.car.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.wattit.car.car.CarSource
import app.wattit.car.data.ApiJson
import app.wattit.car.data.ChargingSetup
import app.wattit.car.data.DriveLogStore
import app.wattit.car.data.HttpResult
import app.wattit.car.data.SetupStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.text.DecimalFormat

/** A permission the driver can grant or refuse, and whether it is granted now. */
data class PermissionLine(val label: String, val granted: Boolean)

enum class Erase { DEPARTURES, SAVINGS }

data class SettingsUi(
    val setup: ChargingSetup = ChargingSetup(),
    val model: String? = null,
    val capacityWh: Int? = null,
    val efficiency: Double? = null,
    val permissions: List<PermissionLine> = emptyList(),
    /** The erase waiting for the driver's yes. */
    val confirming: Erase? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

@Serializable
private data class Deleted(val deleted: Int)

/**
 * Screen 12. The values used in every calculation (place, home charger 7/11 kW, low or high voltage tariff
 * = self_low/self_high, usual target 70/80/90) are kept on the device and replan when changed. "출발 기록
 * 지우기" is `DELETE /api/car/departures`; "절약 기록 새로 시작" drops the device token, so the server sees a
 * new device (the guide's only way to start savings over; there is no delete for savings).
 */
class SettingsController(
    private val scope: CoroutineScope,
    private val car: CarSource,
    private val store: SetupStore,
    private val log: DriveLogStore,
    private val onSetupChanged: () -> Unit,
    private val authed: suspend (suspend (String) -> HttpResult) -> HttpResult?,
    private val deleteDepartures: suspend (token: String) -> HttpResult,
    private val resetToken: suspend () -> Unit,
) {
    private val _ui = MutableStateFlow(SettingsUi())
    val ui: StateFlow<SettingsUi> = _ui.asStateFlow()

    fun open(permissions: List<PermissionLine>) {
        _ui.value = _ui.value.copy(setup = store.load(), permissions = permissions, message = null, confirming = null)
        scope.launch {
            val reading = car.read()
            val efficiency = car.efficiencyKmPerKwh()
            _ui.value = _ui.value.copy(model = reading.model, capacityWh = reading.capacityWh, efficiency = efficiency)
        }
    }

    fun update(setup: ChargingSetup) {
        if (setup == _ui.value.setup) return
        store.save(setup)
        _ui.value = _ui.value.copy(setup = setup, message = null)
        onSetupChanged()
    }

    fun ask(erase: Erase) {
        _ui.value = _ui.value.copy(confirming = erase, message = null)
    }

    fun cancel() {
        _ui.value = _ui.value.copy(confirming = null)
    }

    fun confirm() {
        val erase = _ui.value.confirming ?: return
        _ui.value = _ui.value.copy(confirming = null, busy = true)
        scope.launch {
            val message = when (erase) {
                Erase.DEPARTURES -> {
                    val result = authed(deleteDepartures)
                    if (result is HttpResult.Ok) {
                        // Queued departures would bring the log back.
                        log.pendingDepartures = emptyList()
                        val count = runCatching { ApiJson.json.decodeFromString(Deleted.serializer(), result.body).deleted }.getOrNull()
                        if (count != null) "출발 기록 ${count}건을 지웠어요." else "출발 기록을 지웠어요."
                    } else {
                        failure(result)
                    }
                }
                Erase.SAVINGS -> {
                    // Departures belong to the same device: remove them first so nothing is left behind it.
                    val deleted = authed(deleteDepartures)
                    if (deleted is HttpResult.Ok || deleted == null) {
                        log.pendingDepartures = emptyList()
                        log.pendingSavingId = null
                        log.parkedSoc = null
                        resetToken()
                        "절약 기록을 새로 시작했어요. 이 차는 새 기기로 등록돼요."
                    } else {
                        failure(deleted)
                    }
                }
            }
            _ui.value = _ui.value.copy(busy = false, message = message)
        }
    }

    private fun failure(result: HttpResult?) = when (tokenFailure(result)) {
        TokenFailure.NO_TOKEN -> "기기를 아직 등록하지 못해 지우지 못했어요."
        TokenFailure.OFFLINE -> "서버에 닿지 않아 지우지 못했어요. 인터넷 연결을 확인해 주세요."
        TokenFailure.SERVER -> "서버 오류로 지우지 못했어요. 잠시 뒤 다시 시도해 주세요."
    }
}

/** What screen 12 can ask for. */
class SettingsActions(
    val onUpdate: (ChargingSetup) -> Unit,
    val onAsk: (Erase) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
    val onOpenSettings: () -> Unit,
)

@Composable
fun SettingsScreen(ui: SettingsUi, nav: TopNav, actions: SettingsActions) {
    TwoPanelScreen(nav, emptyList(), left = { size ->
        Eyebrow("계산에 쓰는 값")
        val s = ui.setup
        SettingRow("주로 충전하는 곳") {
            Segmented(listOf("home" to "집", "public" to "공공"), s.place, { actions.onUpdate(s.copy(place = it)) }, Modifier.fillMaxWidth())
        }
        SettingRow("집 충전기 출력") {
            Segmented(listOf(7.0 to "7kW", 11.0 to "11kW"), s.chargerKw, { actions.onUpdate(s.copy(chargerKw = it)) }, Modifier.fillMaxWidth())
        }
        SettingRow("집 전기 요금") {
            Segmented(listOf("self_low" to "저압", "self_high" to "고압"), s.mode, { actions.onUpdate(s.copy(mode = it)) }, Modifier.fillMaxWidth())
        }
        SettingRow("평소 목표 충전", last = true) {
            Segmented(listOf(70 to "70%", 80 to "80%", 90 to "90%"), s.socTarget, { actions.onUpdate(s.copy(socTarget = it)) }, Modifier.fillMaxWidth())
        }
        Push(size)
        HorizontalLine()
        Text(
            "출발 시각은 따로 입력하지 않아도 돼요.\n아침에 처음 출발한 시각을 기억해 다음 날 먼저 물어봐요.",
            style = text(17, color = Palette.Muted),
            modifier = Modifier.padding(top = 14.dp),
        )
    }, right = { size ->
        Eyebrow("차에서 읽은 값")
        InfoRow("차량", ui.model ?: "모름")
        InfoRow("배터리 용량", ui.capacityWh?.let { kwh.format(it / 1000.0) + "kWh" } ?: "모름")
        InfoRow("충전 후 평균 전비", ui.efficiency?.let { kwh.format(it) + "km/kWh" } ?: "모름", last = true)
        Spacer(Modifier.height(28.dp))
        Eyebrow("권한")
        ui.permissions.forEachIndexed { i, p ->
            InfoRow(p.label, if (p.granted) "허용됨" else "허용 안 됨", last = i == ui.permissions.lastIndex, valueColor = if (p.granted) Palette.TealText else Palette.Muted)
        }
        if (ui.permissions.any { !it.granted }) {
            Spacer(Modifier.height(14.dp))
            SecondaryButton(PanelAction("권한 설정 열기", actions.onOpenSettings))
        }
        Push(size)
        ui.message?.let {
            Text(it, style = text(18, FontWeight.SemiBold, Palette.Ink), modifier = Modifier.padding(bottom = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SecondaryButton(PanelAction(if (ui.busy) "지우는 중" else "출발 기록 지우기", { if (!ui.busy) actions.onAsk(Erase.DEPARTURES) }), Modifier.weight(1f))
            SecondaryButton(PanelAction("절약 기록 새로 시작", { if (!ui.busy) actions.onAsk(Erase.SAVINGS) }), Modifier.weight(1f))
        }
    })
    ui.confirming?.let { erase ->
        val (title, body) = when (erase) {
            Erase.DEPARTURES -> "출발 기록을 지울까요?" to "서버에 남은 이 차의 출발 기록을 모두 지워요.\n다음 날부터 다시 기억해요."
            Erase.SAVINGS -> "절약 기록을 새로 시작할까요?" to "이 차를 새 기기로 등록해 절약 합계가 0원부터 다시 쌓여요.\n출발 기록도 함께 지워요."
        }
        AlertDialog(
            onDismissRequest = actions.onCancel,
            // Cancel first so it takes the first focus.
            dismissButton = { TextButton(onClick = actions.onCancel) { Text("취소", style = text(20, FontWeight.SemiBold)) } },
            confirmButton = { TextButton(onClick = actions.onConfirm) { Text(if (erase == Erase.DEPARTURES) "지우기" else "새로 시작", style = text(20, FontWeight.SemiBold, Palette.Navy)) } },
            title = { Text(title, style = text(24, FontWeight.Bold)) },
            text = { Text(body, style = text(19, color = Palette.Muted)) },
        )
    }
}

private val kwh = DecimalFormat("0.0")

@Composable
private fun ColumnScope.SettingRow(label: String, last: Boolean = false, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = text(19), modifier = Modifier.weight(1f).semantics { heading() })
        Spacer(Modifier.width(12.dp))
        androidx.compose.foundation.layout.Box(Modifier.width(if (label == "평소 목표 충전") 300.dp else 220.dp)) { control() }
    }
    if (!last) HorizontalLine()
}

@Composable
private fun InfoRow(label: String, value: String, last: Boolean = false, valueColor: androidx.compose.ui.graphics.Color = Palette.Ink) {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = text(19, color = Palette.Muted), modifier = Modifier.weight(1f))
        Text(value, style = text(24, FontWeight.SemiBold, valueColor))
    }
    if (!last) HorizontalLine()
}
