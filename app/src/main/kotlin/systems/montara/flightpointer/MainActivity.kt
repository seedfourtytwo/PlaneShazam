package systems.montara.flightpointer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import systems.montara.flightpointer.device.AndroidLocationProvider
import systems.montara.flightpointer.device.AndroidOrientationProvider
import systems.montara.flightpointer.device.Camera2FieldOfViewProvider
import systems.montara.flightpointer.engine.LocationProvider
import systems.montara.flightpointer.engine.LocationReading
import systems.montara.flightpointer.engine.ObserverFix
import systems.montara.flightpointer.engine.SkyEngine
import systems.montara.flightpointer.net.AdsbTrafficSource
import systems.montara.flightpointer.ui.SkyScreen

/**
 * Assembling the three layers: the phone's sensors, the engine that decides what
 * is in the sky, and the screen that draws it.
 *
 * The only logic here is the plumbing that cannot live in any of them — who tells
 * whom about the observer's position, and the shape of the camera preview.
 */
class MainActivity : ComponentActivity() {

    /**
     * The latest fix, shared sideways.
     *
     * The orientation sensor needs to know where on Earth the phone is, because
     * the magnetic declination that turns a magnetic bearing into a true one
     * depends on location. Only the location provider knows that, and the engine
     * sits between them, so the fix is tapped as it flows past.
     */
    private val lastFix = MutableStateFlow<ObserverFix?>(null)

    /**
     * The aspect ratio the camera actually gave us, reported back by the UI.
     *
     * The visible field of view depends on it, and the projection depends on the
     * field of view, so this is not cosmetic: guess it and every bubble sits in
     * the wrong place.
     */
    private val previewAspectRatio = MutableStateFlow<Double?>(null)

    private val locationProvider: LocationProvider by lazy {
        FixRecording(AndroidLocationProvider(this), lastFix)
    }

    private val engine: SkyEngine by lazy {
        SkyEngine(
            locationProvider = locationProvider,
            orientationProvider = AndroidOrientationProvider(
                context = this,
                currentFix = { lastFix.value },
            ),
            trafficSource = AdsbTrafficSource(),
            fieldOfViewProvider = Camera2FieldOfViewProvider(
                context = this,
                previewAspectRatio = { previewAspectRatio.value },
            ),
            scope = lifecycleScope,
        )
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Nothing to do with the result: both providers re-check the permission
            // themselves and emit their way out of the blocked state.
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The camera fills the screen, so the app draws behind the system bars and
        // the UI insets its own chrome.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            SkyScreen(
                states = engine.state,
                onTapAircraft = engine::pin,
                onRequestPermissions = ::requestMissingPermissions,
                onPreviewAspectRatio = { ratio -> previewAspectRatio.value = ratio?.toDouble() },
            )
        }

        requestMissingPermissions()
    }

    private fun requestMissingPermissions() {
        val missing = REQUIRED_PERMISSIONS.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    /**
     * Passes location readings straight through while remembering the last real
     * fix, so the orientation provider can ask where we are without the engine
     * having to broker it.
     */
    private class FixRecording(
        private val delegate: LocationProvider,
        private val latest: MutableStateFlow<ObserverFix?>,
    ) : LocationProvider {
        override fun readings(): Flow<LocationReading> =
            delegate.readings().onEach { reading ->
                if (reading is LocationReading.Available) latest.value = reading.fix
            }
    }

    private companion object {
        val REQUIRED_PERMISSIONS = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            // Declared and requested together; see the manifest for why.
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
}
