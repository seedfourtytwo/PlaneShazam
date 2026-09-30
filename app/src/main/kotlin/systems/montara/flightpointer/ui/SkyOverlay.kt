package systems.montara.flightpointer.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.ProjectedCandidate
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Route
import kotlin.math.atan2

/**
 * Everything drawn on the sky itself: a ring on each aircraft the phone is
 * pointed at, a full readout for the one nearest the centre, and a chevron for
 * the ones inside the pointing cone but past the edge of the image.
 *
 * Two rules hold this layer together.
 *
 * **It never picks a winner.** When the cone holds four aircraft the hardware
 * genuinely cannot say which one the user means, so all four are marked and all
 * four are named. The one nearest the centre gets the full readout and the rest
 * get a one-line tag; that is emphasis, not a claim.
 *
 * **Nothing snaps.** Drawn positions come from [SkyMotion], which chases the
 * reported position rather than jumping to it, and does so in the draw phase so
 * that movement costs no recomposition.
 */
@Composable
internal fun SkyOverlay(
    inCone: List<ProjectedCandidate>,
    pinned: IcaoHex?,
    onTapAircraft: (IcaoHex) -> Unit,
    frame: Rect,
    modifier: Modifier = Modifier,
    luminance: LuminanceGrid? = null,
) {
    val motion = rememberSkyMotion()
    val keys = remember(inCone) { inCone.map { it.key }.toSet() }
    SideEffect { motion.forgetAllBut(keys) }

    // Which one gets the full readout: the pinned aircraft if it is up there,
    // otherwise the one nearest the centre, which the engine has put first.
    val detailed = inCone.firstOrNull { it.key == pinned?.value } ?: inCone.firstOrNull()

    Box(modifier.fillMaxSize()) {
        inCone.forEachIndexed { rank, projected ->
            val position = motion.follow(projected.key, projected.pointIn(frame))
            val isPinned = projected.key == pinned?.value
            val isDetailed = projected.key == detailed?.key
            val onTap = { onTapAircraft(projected.candidate.hex) }

            if (!projected.inFrame) {
                EdgeIndicator(position, frame, projected.candidate, isPinned, onTap)
                return@forEachIndexed
            }

            AircraftMarker(
                position = position,
                emphasised = isDetailed,
                pinned = isPinned,
                projected = projected,
                onTap = onTap,
                backgroundLuminance = luminance?.at(projected.x.toFloat(), projected.y.toFloat()),
            )

            // The full readout floats beside its marker only while nothing is
            // pinned. Once something is pinned the detail moves to a card fixed
            // to the screen (PinnedCard), which is what makes a pinned aircraft
            // readable without holding the phone dead still; the marker in the
            // sky keeps saying which aircraft the card is about.
            if (isDetailed && pinned == null) {
                AnchoredPanel(position = position, frame = frame, gap = MARKER_GAP, onTap = onTap) {
                    AircraftReadout(
                        candidate = projected.candidate,
                        route = projected.route,
                        pinned = false,
                    )
                }
            } else {
                // Tags drop further the further down the ranking an aircraft is.
                // Two aircraft a degree apart project to nearly the same pixel,
                // and stacking their labels exactly on top of each other would
                // make a cone with four planes in it look like a rendering bug.
                AnchoredPanel(
                    position = position,
                    frame = frame,
                    gap = TAG_GAP + (TAG_STEP * rank),
                    onTap = onTap,
                ) {
                    SecondaryTag(projected.candidate, isPinned)
                }
            }
        }
    }
}

/** The point on the preview, in pixels, where this candidate's aircraft is. */
private fun ProjectedCandidate.pointIn(frame: Rect): Offset =
    Offset(
        frame.left + (x.toFloat() * frame.width),
        frame.top + (y.toFloat() * frame.height),
    )

internal val ProjectedCandidate.key: String get() = candidate.traffic.aircraft.hex.value

internal val Candidate.hex: IcaoHex get() = traffic.aircraft.hex

/**
 * A faint centre crosshair. It says the app is aiming rather than merely
 * displaying a camera, and it gives the user a target to put the aircraft in,
 * which is what makes "nearest to the centre" a predictable rule to use.
 */
@Composable
internal fun Reticle(frame: Rect, backgroundLuminance: Float? = null) {
    val colours = markColours(Instrument.Phosphor, backgroundLuminance)
    val line by animateColorAsState(colours.line, tween(COLOUR_FADE_MS), label = "reticle")
    val liner by animateColorAsState(colours.liner, tween(COLOUR_FADE_MS), label = "reticleLiner")
    Canvas(Modifier.fillMaxSize()) {
        val centre = frame.center
        val arm = 11.dp.toPx()
        val gap = 5.dp.toPx()
        val colour = line.copy(alpha = 0.7f)
        listOf(
            Offset(-1f, 0f),
            Offset(1f, 0f),
            Offset(0f, -1f),
            Offset(0f, 1f),
        ).forEach { direction ->
            val start = centre + direction * gap
            val end = centre + direction * (gap + arm)
            // A liner under every arm, dark over sky and light over night (see
            // markColours). A thin line alone vanishes against one or the other.
            drawLine(
                color = liner,
                start = start,
                end = end,
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = colour,
                start = start,
                end = end,
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color = colour.copy(alpha = 0.3f), radius = 1.5.dp.toPx(), center = centre)
    }
}

/**
 * The ring drawn on the aircraft, and the tap target that pins it.
 *
 * Deliberately larger than it looks: the ring is 22dp, the touchable box 48dp,
 * because the thing being aimed at is a speck five miles up and the phone is
 * being waved around.
 *
 * When the engine knows which way the aircraft is flying across the screen, a
 * cartoon outline of it sits inside a wider ring, nose first ([drawSilhouette]).
 * Without a heading there is no outline, only the ring: a plane drawn pointing
 * the wrong way is worse than no plane.
 */
@Composable
private fun AircraftMarker(
    position: State<Offset>,
    emphasised: Boolean,
    pinned: Boolean,
    projected: ProjectedCandidate,
    onTap: () -> Unit,
    backgroundLuminance: Float? = null,
) {
    val candidate = projected.candidate
    val heading = projected.screenHeadingDegrees
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    // Eased rather than switched, so crossing from cloud to roofline is a fade
    // and not a flash.
    val colours = markColours(markerTint(emphasised, pinned), backgroundLuminance)
    val tint by animateColorAsState(colours.line, tween(COLOUR_FADE_MS), label = "mark")
    val liner by animateColorAsState(colours.liner, tween(COLOUR_FADE_MS), label = "liner")
    val description = stringResource(
        R.string.cd_aircraft_bubble,
        Readouts.title(candidate),
        Readouts.distance(resources, candidate.sky.slantRangeMeters),
    ) + ", " + stringResource(if (pinned) R.string.tap_to_unpin else R.string.tap_to_pin)
    Box(
        modifier = Modifier
            .size(TARGET_SIZE)
            .graphicsLayer {
                val point = position.value
                translationX = point.x - (size.width / 2f)
                translationY = point.y - (size.height / 2f)
            }
            .clickableNoRipple(interactions, Role.Button, onTap)
            .semanticsLabel(description),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(if (heading != null) SILHOUETTE_RING_SIZE else RING_SIZE)) {
            val radius = size.minDimension / 2f - 1.dp.toPx()
            if (heading != null) {
                drawSilhouette(
                    shape = projected.shape,
                    headingDegrees = heading.toFloat(),
                    tint = tint,
                    liner = liner,
                    radius = radius * SILHOUETTE_SCALE,
                )
            }
            // An under-ring first, contrasting with what is behind: a thin line
            // alone disappears into cloud or night, and this is the one mark that
            // must never be lost.
            drawCircle(
                color = liner,
                radius = radius,
                style = Stroke(width = 3.5.dp.toPx()),
            )
            drawCircle(
                color = tint,
                radius = radius,
                style = Stroke(width = if (emphasised || pinned) 2.dp.toPx() else 1.dp.toPx()),
            )
            if ((emphasised || pinned) && heading == null) {
                drawCircle(color = tint, radius = 1.5.dp.toPx())
            }
        }
    }
}

private fun markerTint(emphasised: Boolean, pinned: Boolean) = when {
    pinned -> Instrument.Caution
    emphasised -> Instrument.Phosphor
    else -> Instrument.PhosphorDim
}

/**
 * A panel tied to a moving point: below it, or above it when the point sits low
 * on the screen, and clamped so the panel never leaves the image even when the
 * aircraft is at the very edge of it.
 *
 * The clamping happens in the graphics layer rather than in layout, so the panel
 * shares the marker's smoothed motion exactly and costs nothing per frame.
 */
@Composable
private fun AnchoredPanel(
    position: State<Offset>,
    frame: Rect,
    gap: Dp,
    onTap: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        Modifier
            .graphicsLayer {
                val point = position.value
                val gapPx = gap.toPx()
                val inset = PANEL_INSET.toPx()
                translationX = (point.x - size.width / 2f).coerceIn(
                    frame.left + inset,
                    (frame.right - inset - size.width).coerceAtLeast(frame.left + inset),
                )
                translationY = if (point.y + gapPx + size.height > frame.bottom - inset) {
                    (point.y - gapPx - size.height).coerceAtLeast(frame.top + inset)
                } else {
                    point.y + gapPx
                }
            }
            .clickableNoRipple(interactions, Role.Button, onTap),
    ) {
        content()
    }
}

/** One line for an aircraft that is in the cone but not the emphasised one. */
@Composable
private fun SecondaryTag(candidate: Candidate, pinned: Boolean) {
    val resources = LocalResources.current
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Box(
        Modifier
            .background(Instrument.Panel, shape)
            .border(1.dp, if (pinned) Instrument.Caution.copy(alpha = 0.8f) else Instrument.HairlineFaint, shape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(
            text = stringResource(
                R.string.joined_three,
                Readouts.title(candidate),
                shortType(resources, candidate),
                Readouts.distance(resources, candidate.sky.slantRangeMeters),
            ),
            style = Instrument.ReadoutSmall.copy(fontSize = 11.sp, color = Instrument.TextSecondary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
    }
}

/**
 * Inside the cone, outside the picture. The cone is round and the screen is not,
 * so an aircraft can be something the phone is genuinely pointed at and still
 * have no pixel to sit on. A clipped bubble would hide it; a chevron pinned to
 * the edge says "swing this way" instead.
 */
@Composable
private fun EdgeIndicator(
    position: State<Offset>,
    frame: Rect,
    candidate: Candidate,
    pinned: Boolean,
    onTap: () -> Unit,
) {
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    val tint = if (pinned) Instrument.Caution else Instrument.Phosphor
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Row(
        modifier = Modifier
            .graphicsLayer {
                val point = position.value
                val inset = EDGE_INSET.toPx()
                // coerceIn throws when the bounds cross, which they do if this
                // ever draws against a frame narrower than twice the inset.
                val x = point.x.coerceIn(
                    frame.left + inset,
                    (frame.right - inset).coerceAtLeast(frame.left + inset),
                )
                val y = point.y.coerceIn(
                    frame.top + inset,
                    (frame.bottom - inset).coerceAtLeast(frame.top + inset),
                )
                translationX = (x - size.width / 2f)
                    .coerceIn(frame.left, (frame.right - size.width).coerceAtLeast(frame.left))
                translationY = (y - size.height / 2f)
                    .coerceIn(frame.top, (frame.bottom - size.height).coerceAtLeast(frame.top))
            }
            .background(Instrument.Panel, shape)
            .border(1.dp, tint.copy(alpha = 0.7f), shape)
            .clickableNoRipple(interactions, Role.Button, onTap)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .semanticsLabel(
                Readouts.title(candidate) + ", " + stringResource(R.string.off_screen_hint),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(
            Modifier
                .size(12.dp)
                .graphicsLayer {
                    val away = position.value - frame.center
                    rotationZ = degreesOf(away)
                },
        ) {
            // A chevron pointing along +x before rotation, so rotationZ aims it
            // at wherever the aircraft actually is.
            val w = size.width
            val h = size.height
            val stroke = 1.6.dp.toPx()
            drawLine(tint, Offset(w * 0.25f, h * 0.15f), Offset(w * 0.75f, h * 0.5f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.75f, h * 0.5f), Offset(w * 0.25f, h * 0.85f), stroke, StrokeCap.Round)
        }
        Text(
            text = stringResource(
                R.string.joined_three,
                Readouts.title(candidate),
                shortType(resources, candidate),
                Readouts.distance(resources, candidate.sky.slantRangeMeters),
            ),
            style = Instrument.ReadoutSmall.copy(fontSize = 11.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
    }
}

/**
 * The answer to "what is that": what it is, where it came from and where it is
 * going, and the four numbers. Metric throughout, because the person holding the
 * phone is not a pilot.
 *
 * What leads is [Readouts.identification]'s decision, not this layout's: a route
 * when there is one, the aircraft type when there is not. The first field test was
 * aimed at a private Citation and got "Route unknown" in the largest type on the
 * card, above everything the app did know.
 */
@Composable
internal fun AircraftReadout(
    candidate: Candidate,
    route: Route?,
    pinned: Boolean,
    modifier: Modifier = Modifier,
    onUnpin: (() -> Unit)? = null,
) {
    val resources = LocalResources.current
    val fix = candidate.traffic.fix
    val track = Readouts.trackOrNull(fix)
    val identification = Readouts.identification(resources, candidate, route)
    InstrumentPanel(
        modifier = modifier.widthIn(max = 272.dp),
        accent = if (pinned) Instrument.Caution.copy(alpha = 0.8f) else Instrument.Hairline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = Readouts.title(candidate),
                    style = Instrument.ReadoutSmall.copy(color = Instrument.Phosphor),
                    maxLines = 1,
                )
                Box(Modifier.weight(1f)) {
                    Hairline(Modifier.padding(horizontal = 2.dp))
                }
                // When pinned, this corner is the way out. A pin with no visible
                // release is a trap: tapping the sky again only pins something
                // else, and nothing on screen says so.
                val unpinLabel = stringResource(R.string.tap_to_unpin)
                Text(
                    text = if (pinned) {
                        stringResource(R.string.pinned_badge).uppercase() + "  ✕"
                    } else {
                        Readouts.fixAge(resources, fix.ageSeconds)
                    },
                    style = Instrument.Legend.copy(
                        color = if (pinned) Instrument.Caution else Instrument.TextSecondary,
                    ),
                    maxLines = 1,
                    modifier = if (pinned && onUnpin != null) {
                        Modifier
                            .clickable(onClick = onUnpin)
                            .semantics { contentDescription = unpinLabel }
                            // A legend-sized label is far under the 48dp a finger
                            // needs, so the target is padded out beyond the text.
                            .padding(horizontal = 10.dp, vertical = 12.dp)
                    } else {
                        Modifier
                    },
                )
            }
            Text(
                text = identification.headline,
                style = Instrument.Headline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = identification.detail,
                style = Instrument.ReadoutSmall.copy(color = Instrument.TextSecondary),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Hairline()
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Field(
                    label = stringResource(R.string.label_distance),
                    value = Readouts.distance(resources, candidate.sky.slantRangeMeters),
                )
                Field(
                    label = stringResource(R.string.label_altitude),
                    value = Readouts.altitude(resources, fix.altitudeMeters),
                )
                Field(
                    label = stringResource(R.string.label_speed),
                    value = Readouts.speed(resources, fix.groundSpeedMps),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackDial(degrees = track, size = 24.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.label_track).uppercase(), style = Instrument.Legend)
                    Text(text = Readouts.track(resources, track), style = Instrument.ReadoutSmall)
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), style = Instrument.Legend, maxLines = 1)
        Text(value, style = Instrument.Readout, maxLines = 1)
    }
}

@Composable
internal fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Instrument.HairlineFaint))
}

/**
 * The direction of travel, on a north-up dial.
 *
 * A dial rather than a bare arrow because the value is a *compass* direction.
 * The feed gives a track over the ground; turning that into "which way it is
 * moving across your screen" would need the aircraft's velocity projected
 * through the camera, which is not in the state. A north-up dial says exactly
 * what is known and no more.
 *
 * Null gets its own drawing — a struck-through dial — because an aircraft that
 * transmits no track must never be drawn flying north.
 */
@Composable
internal fun TrackDial(degrees: Double?, size: Dp, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val tint = if (degrees == null) Instrument.TextSecondary else Instrument.Phosphor
    val description = if (degrees == null) {
        stringResource(R.string.cd_track_absent)
    } else {
        stringResource(R.string.cd_track_arrow, Readouts.cardinal(resources, degrees))
    }
    Canvas(modifier.size(size).semanticsLabel(description)) {
        val radius = this.size.minDimension / 2f - 1.dp.toPx()
        val centre = this.size.center
        drawCircle(
            color = Instrument.HairlineFaint,
            radius = radius,
            center = centre,
            style = Stroke(width = 1.dp.toPx()),
        )
        // North tick: a dial nobody can orient is decoration.
        drawLine(
            color = Instrument.TextSecondary,
            start = centre - Offset(0f, radius),
            end = centre - Offset(0f, radius * 0.62f),
            strokeWidth = 1.dp.toPx(),
        )
        if (degrees == null) {
            drawLine(
                color = tint,
                start = centre + Offset(-radius * 0.6f, radius * 0.6f),
                end = centre + Offset(radius * 0.6f, -radius * 0.6f),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round,
            )
            return@Canvas
        }
        rotate(degrees = degrees.toFloat(), pivot = centre) {
            val tip = centre - Offset(0f, radius * 0.78f)
            val tail = centre + Offset(0f, radius * 0.7f)
            val stroke = 2.dp.toPx()
            drawLine(tint, tail, tip, stroke, StrokeCap.Round)
            drawLine(tint, tip, tip + Offset(-radius * 0.34f, radius * 0.4f), stroke, StrokeCap.Round)
            drawLine(tint, tip, tip + Offset(radius * 0.34f, radius * 0.4f), stroke, StrokeCap.Round)
        }
    }
}

/** The type in as few characters as possible: the code, for a one-line tag or row. */
internal fun shortType(resources: Resources, candidate: Candidate): String =
    candidate.traffic.aircraft.typeCode?.takeIf { it.isNotBlank() }
        ?: Readouts.type(resources, candidate.traffic.aircraft)

private fun degreesOf(vector: Offset): Float =
    (atan2(vector.y.toDouble(), vector.x.toDouble()) * DEGREES_PER_RADIAN).toFloat()

/** The rectangle the camera image actually occupies inside [size]. */
internal fun fittedFrame(size: IntSize, aspectRatio: Float?): Rect {
    val whole = Rect(Offset.Zero, Size(size.width.toFloat(), size.height.toFloat()))
    if (aspectRatio == null || aspectRatio <= 0f || size.width == 0 || size.height == 0) return whole
    val boxAspect = whole.width / whole.height
    return if (aspectRatio > boxAspect) {
        val height = whole.width / aspectRatio
        Rect(0f, (whole.height - height) / 2f, whole.width, (whole.height + height) / 2f)
    } else {
        val width = whole.height * aspectRatio
        Rect((whole.width - width) / 2f, 0f, (whole.width + width) / 2f, whole.height)
    }
}

private const val DEGREES_PER_RADIAN: Double = 180.0 / Math.PI
private val TARGET_SIZE: Dp = 48.dp
private val RING_SIZE: Dp = 22.dp
private const val COLOUR_FADE_MS: Int = 350
private val SILHOUETTE_RING_SIZE: Dp = 42.dp

/** The outline's half-length as a fraction of the ring's radius, leaving a margin. */
private const val SILHOUETTE_SCALE: Float = 0.72f
private val EDGE_INSET: Dp = 26.dp
private val PANEL_INSET: Dp = 8.dp
private val MARKER_GAP: Dp = 30.dp
private val TAG_GAP: Dp = 20.dp
private val TAG_STEP: Dp = 17.dp
