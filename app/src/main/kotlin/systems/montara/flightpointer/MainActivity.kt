package systems.montara.flightpointer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import systems.montara.flightpointer.device.AndroidLocationProvider
import systems.montara.flightpointer.device.AndroidOrientationProvider
import systems.montara.flightpointer.device.Camera2FieldOfViewProvider
import systems.montara.flightpointer.engine.LocationProvider
import systems.montara.flightpointer.engine.LocationReading
import systems.montara.flightpointer.engine.ObserverFix
import systems.montara.flightpointer.engine.OrientationProvider
import systems.montara.flightpointer.engine.OrientationReading
import systems.montara.flightpointer.engine.SkyEngine
import systems.montara.flightpointer.geo.ViewRange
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
        RestartedOnPermissionChange(FixRecording(AndroidLocationProvider(this), lastFix))
    }

    private val orientationProvider: OrientationProvider by lazy {
        RestartedOnPermissionChangeOrientation(
            AndroidOrientationProvider(context = this, currentFix = { lastFix.value }),
        )
    }

    private val engine: SkyEngine by lazy {
        SkyEngine(
            locationProvider = locationProvider,
            orientationProvider = orientationProvider,
            trafficSource = AdsbTrafficSource(),
            fieldOfViewProvider = Camera2FieldOfViewProvider(
                context = this,
                previewAspectRatio = { previewAspectRatio.value },
            ),
            scope = lifecycleScope,
            initialRange = savedRange(),
        )
    }

    /**
     * Whether the camera may run, as the system actually reports it.
     *
     * The engine can only infer this from having no field of view, which is
     * equally true in the moment before the preview has reported its shape.
     * Acting on that inference is what livelocked the first build: the status
     * tore down the camera, and the camera was the only thing that could clear
     * the status.
     */
    private val cameraGranted = MutableStateFlow(false)

    /** Whether the system has been asked yet, which decides what a second tap does. */
    private var hasRequested = false

    /**
     * Bumped whenever the answer to "what are we allowed to do" might have changed.
     *
     * Each provider decides its permissions once, when something starts collecting
     * it — which is correct, and useless on its own: granting a permission does not
     * restart a running flow and does not recreate the activity. So the app would
     * sit on "grant access" forever after the user granted access, behind a button
     * that then had nothing left to ask for. Restarting the flows on this signal is
     * what actually clears that screen.
     */
    private val permissionEpoch = MutableStateFlow(0)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshPermissionState()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The camera fills the screen, so the app draws behind the system bars and
        // the UI insets its own chrome.
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            val cameraPermitted by cameraGranted.collectAsStateWithLifecycle()
            SkyScreen(
                states = engine.state,
                onTapAircraft = engine::togglePin,
                onRequestPermissions = ::requestMissingPermissions,
                onPreviewAspectRatio = { ratio -> previewAspectRatio.value = ratio?.toDouble() },
                cameraPermissionGranted = cameraPermitted,
                onSelectRange = ::selectRange,
            )
        }

        refreshPermissionState()
        requestMissingPermissions()
    }

    override fun onResume() {
        super.onResume()
        // The user may have granted or revoked something in Settings while away.
        refreshPermissionState()
    }

    private fun refreshPermissionState() {
        cameraGranted.value = isGranted(Manifest.permission.CAMERA)
        // Cheap, and the only reliable way to notice a permission the user changed
        // in Settings while the app was in the background.
        permissionEpoch.value += 1
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun requestMissingPermissions() {
        val missing = REQUIRED_PERMISSIONS.filterNot(::isGranted)

        // Nothing to ask for, yet the user is looking at a button that asks. The
        // screen is stale, not the permissions — so re-read them rather than
        // silently doing nothing, which is what made this button feel broken.
        if (missing.isEmpty()) {
            refreshPermissionState()
            return
        }

        // Once a permission has been refused firmly enough, the system stops
        // showing the dialog and `launch` becomes a no-op — a button that does
        // nothing, which is what a user reads as a broken app. Send them to the
        // one place that can still change the answer.
        if (hasRequested && missing.none(::shouldShowRequestPermissionRationale)) {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null),
                ),
            )
            return
        }

        hasRequested = true
        permissionLauncher.launch(missing.toTypedArray())
    }

    /**
     * The range survives a restart. Someone who lives under a quiet sky and
     * always wants the wider view should not have to ask for it every time.
     */
    private fun savedRange(): ViewRange {
        val name = getPreferences(MODE_PRIVATE).getString(PREF_RANGE, null)
        return ViewRange.entries.firstOrNull { it.name == name } ?: ViewRange.DEFAULT
    }

    private fun selectRange(range: ViewRange) {
        engine.setRange(range)
        getPreferences(MODE_PRIVATE).edit().putString(PREF_RANGE, range.name).apply()
    }

    /** Restarts the readings whenever the granted permissions might have changed. */
    private inner class RestartedOnPermissionChange(
        private val delegate: LocationProvider,
    ) : LocationProvider {
        @OptIn(ExperimentalCoroutinesApi::class)
        override fun readings(): Flow<LocationReading> =
            permissionEpoch.flatMapLatest { delegate.readings() }
    }

    /** The same, for the sensors — GrapheneOS lets their permission change too. */
    private inner class RestartedOnPermissionChangeOrientation(
        private val delegate: OrientationProvider,
    ) : OrientationProvider {
        @OptIn(ExperimentalCoroutinesApi::class)
        override fun readings(): Flow<OrientationReading> =
            permissionEpoch.flatMapLatest { delegate.readings() }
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
        const val PREF_RANGE = "view_range"

        val REQUIRED_PERMISSIONS = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            // Declared and requested together; see the manifest for why.
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    }
}
