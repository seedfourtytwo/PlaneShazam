package systems.montara.flightpointer.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
) {
    when (status) {
        SkyStatus.NeedsCameraPermission -> MessageSheet(
            title = stringResource(R.string.perm_camera_title),
            body = stringResource(R.string.perm_camera_body),
            accent = Instrument.Phosphor,
            modifier = modifier,
            action = stringResource(R.string.perm_grant) to onRequestPermissions,
        )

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
 * Pointed at empty sky, everything working.
 *
 * The point of this state is to stop the user waving the phone around hoping. It
 * says how many aircraft are within range and which way the nearest one lies, so
 * there is a direction to turn towards.
 */
@Composable
internal fun NothingInViewStrip(
    status: SkyStatus.NothingInView,
    nearby: List<Candidate>,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current
    val bearing = status.nearestBearingDegrees
    val body = when {
        status.nearbyCount <= 0 -> stringResource(R.string.nothing_body_empty)
        bearing == null -> stringResource(R.string.nothing_no_bearing)
        else -> stringResource(
            R.string.joined_two,
            stringResource(R.string.nothing_nearest, Readouts.cardinal(resources, bearing)),
            stringResource(R.string.nothing_bearing, Readouts.degreesText(resources, bearing)),
        )
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusStrip(
            title = if (status.nearbyCount > 0) {
                pluralStringResource(R.plurals.nearby_count, status.nearbyCount, status.nearbyCount)
            } else {
                stringResource(R.string.nothing_title)
            },
            body = body,
            accent = Instrument.Phosphor,
            trailing = bearing?.let { { BearingDial(degrees = it, size = 54.dp) } },
        )
        // The two or three closest, so "somewhere over there" becomes something
        // specific to look for once the phone is swung round.
        val closest = remember(nearby) { nearby.sortedBy { it.sky.slantRangeMeters }.take(3) }
        if (closest.isNotEmpty()) {
            InstrumentPanel(
                modifier = Modifier.fillMaxWidth(),
                accent = Instrument.HairlineFaint,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 9.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    closest.forEach { candidate ->
                        Text(
                            text = stringResource(
                                R.string.joined_three,
                                Readouts.title(candidate),
                                Readouts.distance(resources, candidate.sky.slantRangeMeters),
                                Readouts.cardinal(resources, candidate.sky.azimuthDegrees),
                            ),
                            style = Instrument.ReadoutSmall.copy(color = Instrument.TextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Which way to turn, north-up, with a long needle.
 *
 * It has to be north-up rather than phone-up: [SkyStatus.NothingInView] gives a
 * true bearing and the state carries no reading of where the phone is currently
 * aimed, so a "turn left" arrow would be invented. North-up plus the bearing
 * spelled out in words is what the data actually supports.
 */
@Composable
internal fun BearingDial(degrees: Double, size: Dp, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val description = stringResource(R.string.cd_bearing_dial, Readouts.cardinal(resources, degrees))
    Canvas(modifier.size(size).semanticsLabel(description)) {
        val radius = this.size.minDimension / 2f - 1.dp.toPx()
        val centre = this.size.center
        drawCircle(
            color = Instrument.HairlineFaint,
            radius = radius,
            center = centre,
            style = Stroke(width = 1.dp.toPx()),
        )
        // Quarter ticks, the north one longer so the dial can be oriented.
        for (quarter in 0..3) {
            rotate(degrees = quarter * 90f, pivot = centre) {
                val length = if (quarter == 0) radius * 0.34f else radius * 0.18f
                drawLine(
                    color = if (quarter == 0) Instrument.TextPrimary else Instrument.HairlineFaint,
                    start = centre - Offset(0f, radius),
                    end = centre - Offset(0f, radius - length),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }
        rotate(degrees = degrees.toFloat(), pivot = centre) {
            val tip = centre - Offset(0f, radius * 0.82f)
            val stroke = 2.dp.toPx()
            drawLine(Instrument.Phosphor, centre, tip, stroke, StrokeCap.Round)
            drawLine(
                Instrument.Phosphor,
                tip,
                tip + Offset(-radius * 0.26f, radius * 0.3f),
                stroke,
                StrokeCap.Round,
            )
            drawLine(
                Instrument.Phosphor,
                tip,
                tip + Offset(radius * 0.26f, radius * 0.3f),
                stroke,
                StrokeCap.Round,
            )
            drawCircle(Instrument.Phosphor, radius = 1.5.dp.toPx(), center = centre)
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
) {
    AircraftReadout(
        candidate = candidate,
        route = route,
        pinned = true,
        modifier = modifier,
    )
}

/** How many other aircraft the cone holds, so the emphasis never reads as a claim. */
@Composable
internal fun ConeSummary(others: Int, modifier: Modifier = Modifier) {
    if (others <= 0) return
    Box(
        modifier
            .background(Instrument.Panel, RoundedCornerShape(Instrument.CornerSmall))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(
            text = pluralStringResource(R.plurals.others_in_cone, others, others),
            style = Instrument.ReadoutSmall.copy(fontSize = 11.sp, color = Instrument.TextSecondary),
        )
    }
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
 */
@Composable
internal fun FeedFooter(
    attribution: Attribution?,
    positionsAgeMillis: Long?,
    modifier: Modifier = Modifier,
) {
    if (attribution == null && positionsAgeMillis == null) return
    val context = LocalContext.current
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .background(Instrument.Panel, RoundedCornerShape(Instrument.CornerSmall))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (positionsAgeMillis != null) {
            Text(
                text = Readouts.positionsAge(resources, positionsAgeMillis),
                style = Instrument.Legend,
            )
        }
        if (attribution != null) {
            Text(
                text = stringResource(R.string.attribution, attribution.name),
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
    }
}
