package systems.montara.flightpointer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.engine.SkyStatus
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
 * @param onZoomRatio the digital zoom the camera has applied, which the
 *   projection has to know about.
 */
@Composable
fun SkyScreen(
    states: StateFlow<SkyState>,
    onTapAircraft: (IcaoHex) -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    onPreviewAspectRatio: (Float?) -> Unit = {},
    onZoomRatio: (Float) -> Unit = {},
    cameraPermissionGranted: Boolean = false,
) {
    val state by states.collectAsStateWithLifecycle()
    SkyScreen(
        state = state,
        onTapAircraft = onTapAircraft,
        onRequestPermissions = onRequestPermissions,
        onPreviewAspectRatio = onPreviewAspectRatio,
        onZoomRatio = onZoomRatio,
        cameraPermissionGranted = cameraPermissionGranted,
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
    onZoomRatio: (Float) -> Unit = {},
    cameraPermissionGranted: Boolean = true,
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    // Pinch to zoom, double-tap to go back. Saved across rotation and process
    // death alike, since the camera is rebuilt on every return anyway.
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    val previewAspectRatio = remember { mutableStateOf<Float?>(null) }
    val status = state.status
    val showsChrome = state.showsChrome()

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
            .onSizeChanged { viewportSize = it }
            // On the whole screen, not the camera view, so a pinch that starts on
            // the letterbox still zooms. Bubbles and the list sit above this and
            // see their taps first.
            .pointerInput(cameraIsLive) {
                if (!cameraIsLive) return@pointerInput
                detectTransformGestures { _, _, change, _ -> zoom = (zoom * change).coerceIn(1f, MAX_ZOOM) }
            }
            .pointerInput(cameraIsLive) {
                if (!cameraIsLive) return@pointerInput
                detectTapGestures(onDoubleTap = { zoom = 1f })
            },
    ) {
        if (cameraIsLive) {
            CameraLayer(
                displayedAspectRatio = previewAspectRatio,
                zoomRequest = zoom,
                onZoomApplied = onZoomRatio,
            )
            Reticle(frame)
        }

        // The sky itself. Held back until the viewport has been measured: with no
        // size there is no rectangle to place a bubble in, and one frame of
        // bubbles piled at the origin is worse than one frame of none.
        if (state.drawsSky() && viewportSize != IntSize.Zero) {
            SkyOverlay(
                inCone = state.inCone,
                pinned = state.pinned,
                onTapAircraft = onTapAircraft,
                frame = frame,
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
            if (showsChrome) {
                CompassWarning(state.orientationAccuracy)
            }
            if (cameraIsLive) {
                ZoomBadge(zoom = zoom, onReset = { zoom = 1f }, modifier = Modifier.align(Alignment.End))
            }
            Spacer(Modifier.weight(1f))
            BottomChrome(state = state, onTapAircraft = onTapAircraft)
        }

        // States where aiming the phone achieves nothing until the user acts.
        // Drawn last so they cover the image and everything on it — except feed
        // trouble while the last positions are still good enough to draw.
        if (!state.ridingOutFeedTrouble()) {
            BlockingStatus(
                status = status,
                onRequestPermissions = onRequestPermissions,
                cameraPermissionGranted = cameraPermissionGranted,
            )
        }

        // Tracking with nothing to draw is not empty sky, it is a fault. Say so,
        // rather than showing a plausible-looking blank screen.
        if (status == SkyStatus.Tracking && state.inCone.isEmpty()) {
            InconsistentStateSheet()
        }
    }
}

/**
 * Feed trouble while the last positions are still fresh enough to draw.
 *
 * The engine keeps them through its staleness grace period, and a single dropped
 * poll blanking the sky would make the grace period pointless. Decided by the
 * positions' freshness, not by what is in view: otherwise panning onto empty sky
 * would flash the full sheet on and off.
 */
private fun SkyState.ridingOutFeedTrouble(): Boolean =
    (status == SkyStatus.Offline || status is SkyStatus.ProviderError) && positionsAgeMillis != null

/** Whether there are bubbles to draw. */
private fun SkyState.drawsSky(): Boolean = inCone.isNotEmpty() &&
    (status == SkyStatus.Tracking || status == SkyStatus.RateLimited || ridingOutFeedTrouble())

/** Whether this state leaves the live image visible and worth annotating. */
private fun SkyState.showsChrome(): Boolean = when (status) {
    SkyStatus.Tracking, SkyStatus.WaitingForFix, SkyStatus.RateLimited, is SkyStatus.NothingInView -> true
    SkyStatus.Offline, is SkyStatus.ProviderError -> ridingOutFeedTrouble()
    SkyStatus.NeedsCameraPermission, SkyStatus.NeedsLocationPermission, SkyStatus.SensorsBlocked,
    SkyStatus.LocationDisabled,
    -> false
}

/**
 * The bottom stack: the pinned readout, the working-but-waiting states, the one
 * list of everything in the sky, how old the positions are, and the data credit —
 * which stays put in every state, because crediting the feed is a condition of
 * using it.
 *
 * The list is last, nearest the thumb, and is the same list in both the tracking and
 * the nothing-in-view states. It used to exist only in the second of them, so the
 * moment an aircraft came into the cone the user's ability to choose a *different*
 * one vanished and was replaced by a count of how many they could not pick from.
 */
@Composable
private fun BottomChrome(state: SkyState, onTapAircraft: (IcaoHex) -> Unit) {
    val status = state.status
    val pinned = state.pinned?.let { hex -> state.inCone.firstOrNull { it.candidate.hex == hex } }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.showsChrome()) {
            if (pinned != null) {
                PinnedCard(
                    candidate = pinned.candidate,
                    route = pinned.route,
                    modifier = Modifier.fillMaxWidth(),
                    onUnpin = { onTapAircraft(pinned.candidate.traffic.aircraft.hex) },
                )
            }
            when (status) {
                is SkyStatus.NothingInView -> NothingInViewStrip(
                    status = status,
                    nearby = state.nearby,
                    pinned = state.pinned,
                    pointingAzimuthDegrees = state.pointingAzimuthDegrees,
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

                // Only reached while the last positions are still fresh; once
                // they go stale these are full sheets instead.
                SkyStatus.Offline -> StatusStrip(
                    title = stringResource(R.string.offline_title),
                    body = stringResource(R.string.last_known_positions_body),
                    accent = Instrument.Caution,
                )

                is SkyStatus.ProviderError -> StatusStrip(
                    title = stringResource(R.string.provider_error_title),
                    body = stringResource(R.string.last_known_positions_body),
                    accent = Instrument.Alert,
                )

                else -> Unit
            }
            // The one affordance that is not self-evident: the bubbles in the sky are
            // tappable too, not just the rows. Dropped as soon as something is
            // selected, when the card and the amber ring are saying it worked.
            if (status == SkyStatus.Tracking && state.pinned == null) {
                Text(
                    text = stringResource(R.string.tap_to_pin).uppercase(),
                    style = Instrument.Legend.copy(shadow = Instrument.FloatingShadow),
                )
            }
            AircraftListPanel(
                inCone = state.inCone,
                nearby = state.nearby,
                selected = state.pinned,
                pointingAzimuthDegrees = state.pointingAzimuthDegrees,
                onTapAircraft = onTapAircraft,
                // Second ceiling, and the one that matters on a short phone: the
                // list may have whatever is left over after the card, the strip and
                // the footer, and not a pixel more. The footer carries the feed's
                // credit, which is a condition of using the feed — it may never be
                // the thing that gets pushed off the bottom of the screen.
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        FeedFooter(
            attribution = state.attribution,
            positionsAgeMillis = state.positionsAgeMillis,
            routeAttribution = state.routeAttribution,
        )
    }
}
