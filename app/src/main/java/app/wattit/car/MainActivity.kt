package app.wattit.car

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.wattit.car.car.GearDriveWatcher
import app.wattit.car.car.KeystoreTokenCipher
import app.wattit.car.car.NoBackupTokenFile
import app.wattit.car.car.PleosCarSource
import app.wattit.car.car.PleosSpeaker
import app.wattit.car.data.DeviceTokens
import app.wattit.car.data.WattitApi
import app.wattit.car.domain.BriefingState
import app.wattit.car.domain.BriefingText
import app.wattit.car.ui.AppTab
import app.wattit.car.ui.BriefingController
import app.wattit.car.ui.BriefingEnd
import app.wattit.car.ui.BriefingScreen
import app.wattit.car.ui.ChargePlanScreen
import app.wattit.car.ui.PlanController
import app.wattit.car.ui.TopNav
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One view model for the app's life (one ignition cycle: the car stops third-party apps when it is
 * switched off), so the briefing runs once per start and survives rotation.
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val car = PleosCarSource(application)
    private val speaker = PleosSpeaker(application)
    private val drive = GearDriveWatcher(application)
    private val api = WattitApi(BuildConfig.API_BASE_URL)
    private val tokens = DeviceTokens(NoBackupTokenFile(application), KeystoreTokenCipher(), api::registerDevice)

    /** Tabs whose screens exist; the others are added by later screens rather than shown empty. */
    val tabs = listOf(AppTab.PLAN)
    private val _tab = MutableStateFlow(AppTab.PLAN)
    val tab = _tab.asStateFlow()

    val plan = PlanController(
        scope = viewModelScope,
        car = car,
        // The calculation works without a token; with one the server keeps a pending saving to confirm later.
        planCall = { request -> api.plan(request, tokens.get()) },
        timelineCall = api::timeline,
        speaker = speaker,
        // The briefing speaks first; the plan's own sentence is read only if there is no briefing.
        speakFirstPlan = false,
    ).also { it.start() }

    val briefing = BriefingController(
        scope = viewModelScope,
        car = car,
        briefingCall = { request -> api.briefing(request, tokens.get()) },
        speaker = speaker,
        drive = drive,
        onEnd = ::briefingEnded,
    ).also { it.start() }

    fun select(tab: AppTab) {
        if (tab in tabs) _tab.value = tab
    }

    private fun briefingEnded(reason: BriefingEnd, shown: BriefingState.Ready?) {
        when (reason) {
            BriefingEnd.NOTHING_TO_SHOW -> plan.requestSpeech()
            BriefingEnd.SHOW_PLAN -> {
                _tab.value = AppTab.PLAN
                // Plan with the departure the briefing assumed, so 01 shows the same night.
                shown?.response?.let(BriefingText::departAt)?.let(plan::useDeparture)
            }
            BriefingEnd.CLOSED, BriefingEnd.DRIVING -> Unit
        }
    }

    override fun onCleared() {
        drive.stop()
        speaker.release()
        car.release()
    }
}

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { App(viewModel, ::openAppSettings) }
    }

    override fun onStart() {
        super.onStart()
        viewModel.plan.setVisible(true)
    }

    override fun onStop() {
        viewModel.plan.setVisible(false)
        super.onStop()
    }

    /** "권한 확인": this app's page in system settings, where the car permissions are listed. */
    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        runCatching { startActivity(intent) }
    }
}

@Composable
private fun App(viewModel: AppViewModel, openSettings: () -> Unit) {
    val briefing by viewModel.briefing.ui.collectAsStateWithLifecycle()
    if (briefing.state != BriefingState.Closed) {
        BriefingScreen(briefing, onShowPlan = viewModel.briefing::showPlan, onClose = viewModel.briefing::close)
        return
    }
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val nav = TopNav.Tabs(viewModel.tabs, tab, viewModel::select)
    when (tab) {
        AppTab.PLAN, AppTab.CHARGERS, AppTab.SAVINGS, AppTab.SETTINGS -> {
            val state by viewModel.plan.state.collectAsStateWithLifecycle()
            ChargePlanScreen(
                state = state,
                onRetryPlan = viewModel.plan::refreshPlan,
                onRetryTariff = viewModel.plan::refreshTariff,
                onOpenSettings = openSettings,
                nav = nav,
            )
        }
    }
}
