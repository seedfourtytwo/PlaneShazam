package systems.montara.flightpointer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.engine.SkyStatus
import systems.montara.flightpointer.geo.ViewRange
import systems.montara.flightpointer.model.IcaoHex

/**
 * The whole app, as one rendering of one [SkyState].
 *
 * It owns no sensors, no location and no engine: everything arrives as
 * parameters, so this screen can be driven by the real engine, by a test, or by a
 * hand-built fake in an `@Preview`.
 *
 * @param states the stream the engine publishes; collected with the lifecycle so
 *   the screen stops asking for frames while the app is in the background.
 * @param onTapAircraft a tap on an aircraft, identified by its ICAO hex. Pinning
 *   is the engine's decision — [SkyState.pinned] is what this screen draws — so
 *   the same tap means both "pin" and "unpin" as far as the UI is concerned.
 * @param onRequestPermissions the single action on the permission screens. This
 *   layer never asks the system itself.
 * @param onSelectRange a tap on the range switcher. Like pinning, the range is
 *   the engine's to hold; [SkyState.range] is what this screen shows as chosen.
 */
@Composable
fun SkyScreen(
    states: StateFlow<SkyState>,
    onTapAircraft: (IcaoHex) -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    onPreviewAspectRatio: (Float?) -> Unit = {},
    cameraPermissionGranted: Boolean = false,
    onSelectRange: (ViewRange) -> Unit = {},
) {
    val state by states.collectAsStateWithLifecycle()
    SkyScreen(
        state = state,
        onTapAircraft = onTapAircraft,
        onRequestPermissions = onRequestPermissions,
        onPreviewAspectRatio = onPreviewAspectRatio,
        cameraPermissionGranted = cameraPermissionGranted,
        onSelectRange = onSelectRange,
        modifier = modifier,
    )
}

/** The same screen for a single [SkyState] value. */
@Composable
fun SkyScreen(
    state: SkyState,
    onTapAircraft: (IcaoHex) -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    onPreviewAspectRatio: (Float?) -> Unit = {},
    cameraPermissionGranted: Boolean = true,
    onSelectRange: (ViewRange) -> Unit = {},
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val previewAspectRatio = remember { mutableStateOf<Float?>(null) }
    // How bright the image is, everywhere on it: written by the camera, read by
    // every mark drawn over the image to pick colours that stand out from it.
    val luminance = remember { mutableStateOf<LuminanceGrid?>(null) }
    // Where each instrument landed, so each can ask how bright the image is
    // behind it. Measured rather than assumed: whether the heading tape sits over
    // the letterbox or over sky depends on the phone and the camera.
    var tapeBounds by remember { mutableStateOf<Rect?>(null) }
    var elevationBounds by remember { mutableStateOf<Rect?>(null) }
    var positionBounds by remember { mutableStateOf<Rect?>(null) }
    val status = state.status

    // The shape of the preview decides the field of view, the field of view decides
    // the projection, and the projection is computed outside the UI — so what the
    // camera actually gave us has to travel back out.
    LaunchedEffect(previewAspectRatio.value) { onPreviewAspectRatio(previewAspectRatio.value) }

    // The camera runs whenever we are allowed to run it, full stop.
    //
    // It used to be gated on the status instead, which livelocked: the preview
    // reported its shape, the status still said NeedsCameraPermission for one more
    // beat, that unmounted the camera, unmounting cleared the shape, and clearing
    // the shape re-created the status. Round and round, with a grant button that
    // did nothing because the permission had been granted all along.
    val cameraIsLive = cameraPermissionGranted
    val frame = fittedFrame(viewportSize, previewAspectRatio.value)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Instrument.Ink)
            .onSizeChanged { viewportSize = it },
    ) {
        if (cameraIsLive) {
            CameraLayer(displayedAspectRatio = previewAspectRatio, luminance = luminance)
            Reticle(frame, backgroundLuminance = luminance.value?.at(0.5f, 0.5f))
        }

        // The sky itself. Held back until the viewport has been measured: with no
        // size there is no rectangle to place a bubble in, and one frame of
        // bubbles piled at the origin is worse than one frame of none.
        if (status == SkyStatus.Tracking && state.inCone.isNotEmpty() && viewportSize != IntSize.Zero) {
            SkyOverlay(
                inCone = state.inCone,
                pinned = state.pinned,
                onTapAircraft = onTapAircraft,
                frame = frame,
                luminance = luminance.value,
            )
        }

        // The instruments down the right edge: how high the camera looks, beside
        // the reticle, where the eye already is when aiming.
        if (status.showsChrome()) {
            ElevationScale(
                elevationDegrees = state.pointingElevationDegrees,
                floorDegrees = state.range.minElevationDegrees,
                backgroundLuminance = luminance.value.behind(elevationBounds, frame),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .safeDrawingPadding()
                    .padding(end = 10.dp)
                    .onGloballyPositioned { elevationBounds = it.boundsInRoot() },
            )
        }

        // Chrome: warnings at the top, everything else along the bottom. Laid out
        // over the whole screen rather than inside the letterbox, so it reads the
        // same whatever aspect ratio the camera turns out to give us.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (status.showsChrome()) {
                HeadingTape(
                    azimuthDegrees = state.pointingAzimuthDegrees,
                    backgroundLuminance = luminance.value.behind(tapeBounds, frame),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .onGloballyPositioned { tapeBounds = it.boundsInRoot() },
                )
                CompassWarning(state.orientationAccuracy)
            }
            Spacer(Modifier.weight(1f))
            BottomChrome(
                state = state,
                onTapAircraft = onTapAircraft,
                onSelectRange = onSelectRange,
                positionModifier = Modifier.onGloballyPositioned { positionBounds = it.boundsInRoot() },
                positionLuminance = luminance.value.behind(positionBounds, frame),
            )
        }

        // States where aiming the phone achieves nothing until the user acts.
        // Drawn last so they cover the image and everything on it.
        BlockingStatus(
            status = status,
            onRequestPermissions = onRequestPermissions,
            cameraPermissionGranted = cameraPermissionGranted,
        )

        // Tracking with nothing to draw is not empty sky, it is a fault. Say so,
        // rather than showing a plausible-looking blank screen.
        if (status == SkyStatus.Tracking && state.inCone.isEmpty()) {
            InconsistentStateSheet()
        }
    }
}

/**
 * How bright the camera image is behind [bounds], or null when that is not over
 * the image at all — the letterbox is black — or nothing has been measured yet.
 */
private fun LuminanceGrid?.behind(bounds: Rect?, frame: Rect): Float? {
    if (this == null || bounds == null || frame.width <= 0f || frame.height <= 0f) return null
    val centre = bounds.center
    if (!frame.contains(centre)) return null
    return at((centre.x - frame.left) / frame.width, (centre.y - frame.top) / frame.height)
}

/** Whether this status leaves the live image visible and worth annotating. */
private fun SkyStatus.showsChrome(): Boolean = when (this) {
    SkyStatus.Tracking, SkyStatus.WaitingForFix, SkyStatus.RateLimited, is SkyStatus.NothingInView -> true
    SkyStatus.NeedsCameraPermission, SkyStatus.NeedsLocationPermission, SkyStatus.SensorsBlocked,
    SkyStatus.LocationDisabled, SkyStatus.Offline, is SkyStatus.ProviderError,
    -> false
}

/**
 * The bottom stack: the pinned readout, what else is in the cone, the
 * working-but-waiting states, the range, how old the positions are, and the data
 * credit — which stays put in every state, because crediting the feed is a
 * condition of using it.
 */
@Composable
private fun BottomChrome(
    state: SkyState,
    onTapAircraft: (IcaoHex) -> Unit,
    onSelectRange: (ViewRange) -> Unit,
    positionModifier: Modifier = Modifier,
    positionLuminance: Float? = null,
) {
    val status = state.status
    val pinned = state.pinned?.let { hex -> state.inCone.firstOrNull { it.candidate.hex == hex } }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (status.showsChrome()) {
            if (pinned != null) {
                PinnedCard(
                    candidate = pinned.candidate,
                    route = pinned.route,
                    modifier = Modifier.fillMaxWidth(),
                    onUnpin = { onTapAircraft(pinned.candidate.traffic.aircraft.hex) },
                )
            }
            if (status == SkyStatus.Tracking) {
                if (state.inCone.size > 1) {
                    ConeSummary(others = state.inCone.size - 1)
                } else if (state.pinned == null && state.inCone.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.tap_to_pin).uppercase(),
                        style = Instrument.Legend.copy(shadow = Instrument.FloatingShadow),
                    )
                }
            }
            when (status) {
                is SkyStatus.NothingInView -> NothingInViewStrip(
                    status = status,
                    nearby = state.nearby,
                    pinned = state.pinned,
                    pointingAzimuthDegrees = state.pointingAzimuthDegrees,
                    onTapAircraft = onTapAircraft,
                    range = state.range,
                )

                SkyStatus.WaitingForFix -> StatusStrip(
                    title = stringResource(R.string.waiting_fix_title),
                    body = stringResource(R.string.waiting_fix_body),
                    accent = Instrument.Phosphor,
                )

                // Deliberate, not broken: the same treatment as any other working
                // state, in caution amber rather than alert red.
                SkyStatus.RateLimited -> StatusStrip(
                    title = stringResource(R.string.rate_limited_title),
                    body = stringResource(R.string.rate_limited_body),
                    accent = Instrument.Caution,
                )

                else -> Unit
            }
            // Only once there is a sky to look further into: before a fix, a
            // range is a setting with nothing to act on.
            if (status == SkyStatus.Tracking || status is SkyStatus.NothingInView || status == SkyStatus.RateLimited) {
                RangeSwitcher(selected = state.range, onSelect = onSelectRange)
            }
        }
        FeedFooter(
            attribution = state.attribution,
            positionsAgeMillis = state.positionsAgeMillis,
        )
        if (status.showsChrome()) {
            PositionLine(state.observerFix, modifier = positionModifier, backgroundLuminance = positionLuminance)
        }
    }
}
