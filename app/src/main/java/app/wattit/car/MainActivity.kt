package app.wattit.car

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.wattit.car.car.KeystoreTokenCipher
import app.wattit.car.car.NoBackupTokenFile
import app.wattit.car.car.PleosCarSource
import app.wattit.car.car.PleosSpeaker
import app.wattit.car.data.DeviceTokens
import app.wattit.car.data.WattitApi
import app.wattit.car.ui.ChargePlanScreen
import app.wattit.car.ui.PlanController

class PlanViewModel(application: Application) : AndroidViewModel(application) {
    private val car = PleosCarSource(application)
    private val speaker = PleosSpeaker(application)
    private val api = WattitApi(BuildConfig.API_BASE_URL)
    private val tokens = DeviceTokens(NoBackupTokenFile(application), KeystoreTokenCipher(), api::registerDevice)

    val controller = PlanController(
        scope = viewModelScope,
        car = car,
        // The calculation works without a token; with one the server keeps a pending saving to confirm later.
        planCall = { request -> api.plan(request, tokens.get()) },
        timelineCall = api::timeline,
        speaker = speaker,
    ).also { it.start() }

    override fun onCleared() {
        speaker.release()
        car.release()
    }
}

class MainActivity : ComponentActivity() {
    private val viewModel: PlanViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.controller.state.collectAsStateWithLifecycle()
            ChargePlanScreen(
                state = state,
                onRetryPlan = viewModel.controller::refreshPlan,
                onRetryTariff = viewModel.controller::refreshTariff,
                onOpenSettings = ::openAppSettings,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.controller.setVisible(true)
    }

    override fun onStop() {
        viewModel.controller.setVisible(false)
        super.onStop()
    }

    /** "권한 확인": this app's page in system settings, where the car permissions are listed. */
    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        runCatching { startActivity(intent) }
    }
}
