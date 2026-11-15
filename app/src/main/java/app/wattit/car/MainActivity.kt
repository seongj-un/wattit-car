package app.wattit.car

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.wattit.car.car.EvChargeStateWatcher
import app.wattit.car.car.GearDriveWatcher
import app.wattit.car.car.GearReader
import app.wattit.car.car.KeystoreTokenCipher
import app.wattit.car.car.NoBackupTokenFile
import app.wattit.car.car.PleosCarSource
import app.wattit.car.car.PleosLocation
import app.wattit.car.car.PleosNavi
import app.wattit.car.car.PleosSpeaker
import app.wattit.car.data.DeviceTokens
import app.wattit.car.data.PrefsSetupStore
import app.wattit.car.data.WattitApi
import app.wattit.car.domain.BriefingState
import app.wattit.car.domain.BriefingText
import app.wattit.car.domain.LeakState
import app.wattit.car.domain.RouteState
import app.wattit.car.domain.TargetState
import app.wattit.car.ui.AppTab
import app.wattit.car.ui.BriefingController
import app.wattit.car.ui.BriefingEnd
import app.wattit.car.ui.BriefingScreen
import app.wattit.car.ui.ChargePlanScreen
import app.wattit.car.ui.ChargersActions
import app.wattit.car.ui.ChargersController
import app.wattit.car.ui.ChargersScreen
import app.wattit.car.ui.RouteActions
import app.wattit.car.ui.RouteController
import app.wattit.car.ui.RouteScreen
import app.wattit.car.ui.LeakContext
import app.wattit.car.ui.LeakController
import app.wattit.car.ui.LeakScreen
import app.wattit.car.ui.PlanActions
import app.wattit.car.ui.PlanController
import app.wattit.car.ui.TargetController
import app.wattit.car.ui.TargetScreen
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
    private val charging = EvChargeStateWatcher(application)
    private val navi = PleosNavi(application)
    private val gear = GearReader(application)
    private val fused = PleosLocation(application)

    /** Set by the activity once pleos.car.permission.FUSED_LOCATION is granted. */
    @Volatile var locationAllowed = false
    private val api = WattitApi(BuildConfig.API_BASE_URL)
    private val tokens = DeviceTokens(NoBackupTokenFile(application), KeystoreTokenCipher(), api::registerDevice)
    val setupStore = PrefsSetupStore(application)

    /** Tabs whose screens exist; the others are added by later screens rather than shown empty. */
    val tabs = listOf(AppTab.PLAN, AppTab.CHARGERS)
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
        setup = setupStore::load,
    ).also { it.start() }

    val briefing = BriefingController(
        scope = viewModelScope,
        car = car,
        briefingCall = { request -> api.briefing(request, tokens.get()) },
        speaker = speaker,
        drive = drive,
        onEnd = ::briefingEnded,
        setup = setupStore::load,
    ).also { it.start() }

    val leak = LeakController(
        scope = viewModelScope,
        car = car,
        leakCall = { request -> api.leakCheck(request, tokens.get()) },
        speaker = speaker,
        charging = charging,
        setup = setupStore::load,
        saveSetup = setupStore::save,
    )

    val target = TargetController(
        scope = viewModelScope,
        car = car,
        navi = navi,
        isParked = gear::isParked,
        targetCall = api::chargeTarget,
        setup = setupStore::load,
    )

    /** The navigation's position first (it follows the route), else the last fused fix when allowed. */
    private suspend fun location() = navi.currentLocation() ?: if (locationAllowed) fused.last() else null

    val chargers = ChargersController(
        scope = viewModelScope,
        location = ::location,
        chargersCall = api::chargers,
        navi = navi,
    )

    val route = RouteController(
        scope = viewModelScope,
        car = car,
        navi = navi,
        fallbackLocation = { if (locationAllowed) fused.last() else null },
        routeCall = api::routeChargers,
    )

    fun select(tab: AppTab) {
        if (tab !in tabs) return
        if (tab != AppTab.CHARGERS) route.close()
        _tab.value = tab
    }

    /** Plan to the charge-target screen's result, or back to the usual target. */
    fun useTarget(value: Int?) {
        target.close()
        _tab.value = AppTab.PLAN
        plan.useTarget(value)
    }

    /** "예약 값 보기" on screen 05: the plan tab with the same calculation. */
    fun leakToPlan() {
        leak.close()
        _tab.value = AppTab.PLAN
        plan.refreshPlan()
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
        charging.stop()
        navi.release()
        fused.release()
        speaker.release()
        car.release()
    }
}

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    /** android.car.permission.CAR_ENERGY is dangerous: asked the first time the driver uses the leak check. */
    private val askEnergy = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.leak.watch()
        viewModel.leak.askNow()
    }

    /** pleos.car.permission.FUSED_LOCATION is dangerous: asked the first time the driver opens the charger tab. */
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.locationAllowed = granted
        viewModel.chargers.load(locationRefused = !granted)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hasEnergyPermission()) viewModel.leak.watch()
        viewModel.locationAllowed = granted(LOCATION)
        setContent { App(viewModel, ::openAppSettings, ::chargingPressed, ::openChargers) }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /** The charger tab: ask for the location once, then load either way (the navigation may know the position). */
    private fun openChargers() {
        viewModel.select(AppTab.CHARGERS)
        val prefs = getSharedPreferences("permissions", MODE_PRIVATE)
        when {
            granted(LOCATION) -> {
                viewModel.locationAllowed = true
                viewModel.chargers.load(locationRefused = false)
            }
            prefs.getBoolean(LOCATION, false) -> viewModel.chargers.load(locationRefused = true)
            else -> {
                prefs.edit().putBoolean(LOCATION, true).apply()
                askLocation.launch(LOCATION)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.plan.setVisible(true)
    }

    override fun onStop() {
        viewModel.plan.setVisible(false)
        super.onStop()
    }

    private fun hasEnergyPermission() =
        ContextCompat.checkSelfPermission(this, ENERGY) == PackageManager.PERMISSION_GRANTED

    /** "충전 중이에요": ask for the charging state once, then check either way. */
    private fun chargingPressed() {
        val prefs = getSharedPreferences("permissions", MODE_PRIVATE)
        if (hasEnergyPermission() || prefs.getBoolean(ENERGY, false)) {
            viewModel.leak.askNow()
        } else {
            prefs.edit().putBoolean(ENERGY, true).apply()
            askEnergy.launch(ENERGY)
        }
    }

    /** "권한 확인": this app's page in system settings, where the car permissions are listed. */
    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        runCatching { startActivity(intent) }
    }

    private companion object {
        const val ENERGY = "android.car.permission.CAR_ENERGY"
        const val LOCATION = "pleos.car.permission.FUSED_LOCATION"
    }
}

@Composable
private fun App(viewModel: AppViewModel, openSettings: () -> Unit, chargingPressed: () -> Unit, openChargers: () -> Unit) {
    val briefing by viewModel.briefing.ui.collectAsStateWithLifecycle()
    if (briefing.state != BriefingState.Closed) {
        BriefingScreen(briefing, onShowPlan = viewModel.briefing::showPlan, onClose = viewModel.briefing::close)
        return
    }
    val planState by viewModel.plan.state.collectAsStateWithLifecycle()
    val leak by viewModel.leak.state.collectAsStateWithLifecycle()
    if (leak != LeakState.Hidden) {
        LeakScreen(
            state = leak,
            context = LeakContext(viewModel.setupStore.load(), planState.tariff, java.time.ZonedDateTime.now(app.wattit.car.domain.KST)),
            onCheck = viewModel.leak::check,
            onRetry = viewModel.leak::retry,
            onShowPlan = viewModel::leakToPlan,
            onClose = viewModel.leak::close,
            onRetryTariff = viewModel.plan::refreshTariff,
        )
        return
    }
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val nav = TopNav.Tabs(viewModel.tabs, tab) { picked -> if (picked == AppTab.CHARGERS) openChargers() else viewModel.select(picked) }
    val target by viewModel.target.state.collectAsStateWithLifecycle()
    if (target != TargetState.Hidden) {
        TargetScreen(
            state = target,
            nav = nav,
            onPickDistance = viewModel.target::pickDistance,
            onUseTarget = viewModel::useTarget,
            onUsual = { viewModel.useTarget(null) },
            onRetry = viewModel.target::retry,
            onClose = viewModel.target::close,
        )
        return
    }
    val watching by viewModel.leak.watching.collectAsStateWithLifecycle()
    when (tab) {
        AppTab.CHARGERS -> {
            val route by viewModel.route.ui.collectAsStateWithLifecycle()
            val chargers by viewModel.chargers.ui.collectAsStateWithLifecycle()
            if (route.state != RouteState.Hidden) {
                RouteScreen(
                    route,
                    nav,
                    RouteActions(
                        onSelect = viewModel.route::select,
                        onAdd = viewModel.route::addWaypoint,
                        onNext = viewModel.route::next,
                        onRetry = viewModel.route::open,
                        onClose = viewModel.route::close,
                    ),
                )
            } else {
                ChargersScreen(
                    chargers,
                    nav,
                    ChargersActions(
                        onFilter = viewModel.chargers::setFilter,
                        onSelect = viewModel.chargers::select,
                        onGuide = viewModel.chargers::guide,
                        onRoute = viewModel.route::open,
                        onRetry = { viewModel.chargers.load() },
                        onOpenSettings = openSettings,
                    ),
                )
            }
        }
        AppTab.PLAN, AppTab.SAVINGS, AppTab.SETTINGS -> ChargePlanScreen(
            state = planState,
            onRetryPlan = viewModel.plan::refreshPlan,
            onRetryTariff = viewModel.plan::refreshTariff,
            onOpenSettings = openSettings,
            nav = nav,
            actions = PlanActions(
                onTarget = viewModel.target::open,
                // Shown while the car's charging state is not watched (no permission or no property).
                onCharging = if (watching) null else chargingPressed,
            ),
        )
    }
}
