package systems.montara.flightpointer.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.Attribution
import systems.montara.flightpointer.engine.SkyStatus
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Route

/**
 * The screens where there is nothing in the sky to label.
 *
 * These carry the app. Its data *is* the product, so it cannot go quiet: every
 * reason for an empty screen gets its own words, and the words say what to do
 * next rather than what went wrong internally.
 *
 * Two treatments, and which one a state gets is a judgement about whether the
 * camera is still worth looking at:
 *
 *  - [MessageSheet] dims the image and takes the screen. For states where
 *    pointing the phone achieves nothing until the user acts.
 *  - [StatusStrip] sits at the bottom over a live image. For states that are
 *    working-but-waiting: looking for a fix, deliberately slowed down, or
 *    pointed at empty sky — all of which the user can usefully keep aiming
 *    through.
 */
@Composable
internal fun BlockingStatus(
    status: SkyStatus,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    cameraPermissionGranted: Boolean = false,
) {
    when (status) {
        // The engine infers this from having no field of view, which is also true
        // in the second before the camera has reported its shape. Only the Activity
        // knows whether the permission is actually missing, so when it is granted
        // this is a wait, not a refusal — and it must not block, because blocking
        // would tear down the very camera we are waiting on.
        SkyStatus.NeedsCameraPermission -> if (cameraPermissionGranted) {
            MessageSheet(
                title = stringResource(R.string.camera_starting_title),
                body = stringResource(R.string.camera_starting_body),
                accent = Instrument.Phosphor,
                modifier = modifier,
            )
        } else {
            MessageSheet(
                title = stringResource(R.string.perm_camera_title),
                body = stringResource(R.string.perm_camera_body),
                accent = Instrument.Phosphor,
                modifier = modifier,
                action = stringResource(R.string.perm_grant) to onRequestPermissions,
            )
        }

        SkyStatus.NeedsLocationPermission -> MessageSheet(
            title = stringResource(R.string.perm_location_title),
            body = stringResource(R.string.perm_location_body),
            accent = Instrument.Phosphor,
            modifier = modifier,
            action = stringResource(R.string.perm_grant) to onRequestPermissions,
        )

        // Nothing can ask for this one, so the only useful thing to show is the
        // exact path through Settings.
        SkyStatus.SensorsBlocked -> MessageSheet(
            title = stringResource(R.string.sensors_title),
            body = stringResource(R.string.sensors_body),
            accent = Instrument.Caution,
            modifier = modifier,
            detail = stringResource(R.string.sensors_path),
        )

        SkyStatus.LocationDisabled -> MessageSheet(
            title = stringResource(R.string.location_disabled_title),
            body = stringResource(R.string.location_disabled_body),
            accent = Instrument.Caution,
            modifier = modifier,
        )

        SkyStatus.Offline -> MessageSheet(
            title = stringResource(R.string.offline_title),
            body = stringResource(R.string.offline_body),
            accent = Instrument.Caution,
            modifier = modifier,
        )

        is SkyStatus.ProviderError -> MessageSheet(
            title = stringResource(R.string.provider_error_title),
            body = stringResource(R.string.provider_error_body),
            accent = Instrument.Alert,
            modifier = modifier,
            detail = status.detail?.let { stringResource(R.string.provider_error_detail, it) },
        )

        SkyStatus.WaitingForFix, SkyStatus.RateLimited, SkyStatus.Tracking,
        is SkyStatus.NothingInView,
        -> Unit
    }
}

/** Shown when the state claims to be tracking but handed the screen nothing to draw. */
@Composable
internal fun InconsistentStateSheet(modifier: Modifier = Modifier) {
    MessageSheet(
        title = stringResource(R.string.inconsistent_title),
        body = stringResource(R.string.inconsistent_body),
        accent = Instrument.Alert,
        modifier = modifier,
    )
}

/**
 * A dark sheet with one thing to read and at most one thing to do.
 *
 * The scrim is nearly opaque on purpose: this text has to be readable with the
 * camera pointed at a white sky.
 */
@Composable
internal fun MessageSheet(
    title: String,
    body: String,
    accent: Color,
    modifier: Modifier = Modifier,
    detail: String? = null,
    action: Pair<String, () -> Unit>? = null,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Instrument.Sheet)
            .padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(width = 34.dp, height = 2.dp).background(accent))
            Text(title, style = Instrument.Title)
            Text(body, style = Instrument.Body)
            if (detail != null) {
                InstrumentPanel(accent = accent.copy(alpha = 0.45f)) {
                    Text(detail, style = Instrument.ReadoutSmall.copy(lineHeight = 18.sp))
                }
            }
            if (action != null) {
                InstrumentButton(text = action.first, onClick = action.second)
            }
        }
    }
}

/**
 * The low-profile status line: the image stays live and readable underneath,
 * because in these states the user can usefully keep aiming.
 */
@Composable
internal fun StatusStrip(
    title: String,
    body: String,
    accent: Color,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    InstrumentPanel(
        modifier = modifier.fillMaxWidth(),
        accent = accent.copy(alpha = 0.5f),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 11.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(title.uppercase(), style = Instrument.Legend.copy(color = accent))
                Text(body, style = Instrument.Body.copy(color = Instrument.TextPrimary))
            }
            if (trailing != null) trailing()
        }
    }
}

/**
 * The compass warning.
 *
 * At LOW or UNRELIABLE the bubbles are in roughly the right place rather than the
 * right place, which the user cannot possibly tell by looking. Saying so is the
 * difference between a wrong app and an honest one — and the fix is a physical
 * gesture, so it has to be described, not named.
 */
@Composable
internal fun CompassWarning(accuracy: OrientationAccuracy, modifier: Modifier = Modifier) {
    if (accuracy != OrientationAccuracy.LOW && accuracy != OrientationAccuracy.UNRELIABLE) return
    val unreliable = accuracy == OrientationAccuracy.UNRELIABLE
    StatusStrip(
        title = stringResource(
            if (unreliable) R.string.compass_unreliable_title else R.string.compass_low_title,
        ),
        body = stringResource(R.string.compass_body),
        accent = if (unreliable) Instrument.Alert else Instrument.Caution,
        modifier = modifier,
        trailing = { FigureOfEight(size = 46.dp) },
    )
}

/** The gesture, drawn. Words describe it; this shows it. */
@Composable
private fun FigureOfEight(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val w = this.size.width
        val h = this.size.height
        val radius = h * 0.22f
        drawCircle(
            color = Instrument.Caution.copy(alpha = 0.85f),
            radius = radius,
            center = Offset(w / 2f, h * 0.28f),
            style = stroke,
        )
        drawCircle(
            color = Instrument.Caution.copy(alpha = 0.85f),
            radius = radius,
            center = Offset(w / 2f, h * 0.72f),
            style = stroke,
        )
    }
}

/**
 * The pinned aircraft's readout, docked to the screen rather than to the sky.
 *
 * Pinning exists because reading six facts off a panel that is tracking a moving
 * aeroplane means holding the phone perfectly still. Once pinned, the numbers
 * stop moving — the ring in the sky keeps following the aircraft so it is still
 * obvious which one this is.
 */
@Composable
internal fun PinnedCard(
    candidate: Candidate,
    route: Route?,
    modifier: Modifier = Modifier,
    onUnpin: (() -> Unit)? = null,
) {
    // The whole card releases the pin, not just the cross in its corner. Someone
    // who pinned by tapping looks for the way out by tapping the same thing, and
    // a card-sized target beats hunting for a small glyph while holding a phone
    // up at the sky. The cross stays because a tap target nobody can see is not
    // a feature.
    AircraftReadout(
        candidate = candidate,
        route = route,
        pinned = true,
        modifier = if (onUnpin != null) modifier.clickable(onClick = onUnpin) else modifier,
        onUnpin = onUnpin,
    )
}

/**
 * The permanent footer: how old the positions on screen are, and who the traffic
 * comes from.
 *
 * The credit is a condition of using adsb.fi's feed, so it is not hidden behind a
 * menu and not faded into the image — it is present in every single state,
 * including the error sheets.
 *
 * The age sits next to it because it belongs to the same admission: what is drawn
 * is where the aircraft was a second or two ago, carried forward, not where it is.
 *
 * The route credit joins them only while a route from that source is on screen.
 */
@Composable
internal fun FeedFooter(
    attribution: Attribution?,
    positionsAgeMillis: Long?,
    modifier: Modifier = Modifier,
    routeAttribution: Attribution? = null,
) {
    if (attribution == null && positionsAgeMillis == null && routeAttribution == null) return
    val resources = LocalResources.current
    // Wraps rather than squeezes: with the route credit there are three items,
    // more than a phone's width holds on one line.
    FlowRow(
        modifier = modifier
            .background(Instrument.Panel, RoundedCornerShape(Instrument.CornerSmall))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (positionsAgeMillis != null) {
            Text(
                text = Readouts.positionsAge(resources, positionsAgeMillis),
                style = Instrument.Legend,
            )
        }
        if (attribution != null) {
            CreditLink(attribution, stringResource(R.string.attribution, attribution.name))
        }
        if (routeAttribution != null) {
            CreditLink(routeAttribution, stringResource(R.string.route_attribution, routeAttribution.name))
        }
    }
}

/** A data source's credit, opening its site when tapped. */
@Composable
private fun CreditLink(attribution: Attribution, label: String) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    Text(
        text = label,
        style = Instrument.Legend.copy(
            color = Instrument.Phosphor,
            textDecoration = TextDecoration.Underline,
        ),
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clickableNoRipple(interactions, Role.Button) {
                val intent = Intent(Intent.ACTION_VIEW, attribution.url.toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }
            .semanticsLabel(
                resources.getString(R.string.cd_attribution_link, attribution.name),
            ),
    )
}

/**
 * How far the camera is zoomed, shown only once it is — and the way back, for
 * anyone who does not know the double-tap.
 */
@Composable
internal fun ZoomBadge(zoom: Float, onReset: () -> Unit, modifier: Modifier = Modifier) {
    if (zoom < ZOOM_SHOWN_FROM) return
    val locale = LocalConfiguration.current.locales[0]
    val figure = String.format(locale, "%.1f", zoom)
    val description = stringResource(R.string.cd_zoom_reset, figure)
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier
            .background(Instrument.Panel, RoundedCornerShape(Instrument.CornerSmall))
            .clickableNoRipple(interactions, Role.Button, onReset)
            .semanticsLabel(description)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(text = stringResource(R.string.zoom_level, figure), style = Instrument.Legend)
    }
}

/** Below this the image is, to the eye, not zoomed; a "1.0×" badge would be noise. */
private const val ZOOM_SHOWN_FROM: Float = 1.05f
