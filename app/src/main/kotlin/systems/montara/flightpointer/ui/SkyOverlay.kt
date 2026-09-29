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
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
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
 * **It never picks a winner — but the user may.** When the cone holds four
 * aircraft the hardware genuinely cannot say which one the user means, so all four
 * are marked and all four are named. The one nearest the centre gets the full
 * readout and the rest get a one-line tag; that is emphasis, not a claim. Once the
 * user themselves chooses one, though, the claim is theirs and the drawing says so
 * loudly: their aircraft goes amber and heavy, everything else steps back to dim
 * cyan, and the amber one is drawn last so nothing can cover it.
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
) {
    val motion = rememberSkyMotion()
    val keys = remember(inCone) { inCone.map { it.key }.toSet() }
    SideEffect { motion.forgetAllBut(keys) }

    // Which one gets the full readout: the pinned aircraft if it is up there,
    // otherwise the one nearest the centre, which the engine has put first.
    val detailed = inCone.firstOrNull { it.key == pinned?.value } ?: inCone.firstOrNull()

    // Selected last, so the one mark the user is actually hunting for can never end
    // up underneath somebody else's tag. The sort is stable, so everything else
    // keeps the engine's order — and each aircraft keeps its original rank, which is
    // what steps the tags apart vertically.
    val order = remember(inCone, pinned) {
        inCone.withIndex().sortedBy { (_, projected) -> if (projected.key == pinned?.value) 1 else 0 }
    }

    Box(modifier.fillMaxSize()) {
        order.forEach { (rank, projected) ->
            val position = motion.follow(projected.key, projected.pointIn(frame))
            val isPinned = projected.key == pinned?.value
            val isDetailed = projected.key == detailed?.key
            val onTap = { onTapAircraft(projected.candidate.hex) }

            if (!projected.inFrame) {
                EdgeIndicator(position, frame, projected.candidate, isPinned, onTap)
                return@forEach
            }

            AircraftMarker(
                position = position,
                emphasised = isDetailed,
                selected = isPinned,
                otherSelected = pinned != null && !isPinned,
                candidate = projected.candidate,
                onTap = onTap,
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
            } else if (isPinned) {
                // Named, not just circled. A user who picked a row from the list and
                // looked up needs to read the same callsign back off the sky before
                // they will believe the app marked the right aeroplane.
                AnchoredPanel(
                    position = position,
                    frame = frame,
                    gap = SELECTED_TAG_GAP,
                    onTap = onTap,
                ) {
                    SelectedTag(projected.candidate)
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
                    SecondaryTag(projected.candidate, receded = pinned != null)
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
internal fun Reticle(frame: Rect) {
    Canvas(Modifier.fillMaxSize()) {
        val centre = frame.center
        val arm = 11.dp.toPx()
        val gap = 5.dp.toPx()
        val colour = Instrument.Phosphor.copy(alpha = 0.55f)
        listOf(
            Offset(-1f, 0f),
            Offset(1f, 0f),
            Offset(0f, -1f),
            Offset(0f, 1f),
        ).forEach { direction ->
            val start = centre + direction * gap
            val end = centre + direction * (gap + arm)
            // Dark liner under every arm. A thin cyan line alone vanishes against
            // a white sky, which is the one background this app is guaranteed to
            // be pointed at.
            drawLine(
                color = Instrument.Ink.copy(alpha = 0.5f),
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
 * The ring drawn on the aircraft, and the tap target that selects it.
 *
 * Deliberately larger than it looks: the ring is 22dp, the touchable box 48dp,
 * because the thing being aimed at is a speck five miles up and the phone is
 * being waved around.
 *
 * The selected aircraft gets a different mark, not a differently coloured one. A
 * thin amber circle among thin cyan circles is a colour difference, and colour is
 * exactly what a bright sky, a dark hillside and a colour-blind user each take
 * away — so the chosen one also gets a heavier ring, a halo outside it, four ticks
 * and a pip in the middle. It is meant to be findable at arm's length in one glance,
 * because that glance is the whole promise of picking a row from the list.
 */
@Composable
private fun AircraftMarker(
    position: State<Offset>,
    emphasised: Boolean,
    selected: Boolean,
    otherSelected: Boolean,
    candidate: Candidate,
    onTap: () -> Unit,
) {
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    val tint = markerTint(emphasised, selected, otherSelected)
    val description = stringResource(
        R.string.cd_aircraft_bubble,
        Readouts.title(candidate),
        Readouts.distance(resources, candidate.sky.slantRangeMeters),
    ) + ", " + stringResource(if (selected) R.string.tap_to_unpin else R.string.tap_to_pin)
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
        Canvas(Modifier.size(if (selected) SELECTED_RING_SIZE else RING_SIZE)) {
            val outer = size.minDimension / 2f - 1.dp.toPx()
            if (!selected) {
                // A dark under-ring first: over bright cloud a thin cyan circle
                // disappears, and this is the one mark that must never be lost.
                drawCircle(
                    color = Instrument.Ink.copy(alpha = 0.6f),
                    radius = outer,
                    style = Stroke(width = 3.5.dp.toPx()),
                )
                drawCircle(
                    color = tint,
                    radius = outer,
                    style = Stroke(width = if (emphasised) 2.dp.toPx() else 1.dp.toPx()),
                )
                if (emphasised) drawCircle(color = tint, radius = 1.5.dp.toPx())
                return@Canvas
            }
            val ring = outer * 0.55f
            drawCircle(
                color = Instrument.Ink.copy(alpha = 0.7f),
                radius = ring,
                style = Stroke(width = 5.5.dp.toPx()),
            )
            drawCircle(color = tint, radius = ring, style = Stroke(width = 3.dp.toPx()))
            drawCircle(
                color = tint.copy(alpha = 0.35f),
                radius = outer * 0.95f,
                style = Stroke(width = 1.5.dp.toPx()),
            )
            drawCircle(color = tint, radius = 2.dp.toPx())
            // Ticks on the diagonals, so they never line up with the ring's own
            // edge and never hide the aircraft itself behind a stroke.
            for (quarter in 0..3) {
                rotate(degrees = 45f + (quarter * 90f), pivot = center) {
                    val start = center - Offset(0f, ring + 2.dp.toPx())
                    val end = center - Offset(0f, outer * 0.95f)
                    drawLine(
                        color = Instrument.Ink.copy(alpha = 0.6f),
                        start = start,
                        end = end,
                        strokeWidth = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = tint,
                        start = start,
                        end = end,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/**
 * Everything that is not the user's choice steps back once they have made one.
 *
 * Without that, the amber ring competes with a bright cyan one belonging to whatever
 * happens to be nearest the centre of the screen, and the screen contradicts the
 * selection the user just made.
 */
private fun markerTint(emphasised: Boolean, selected: Boolean, otherSelected: Boolean) = when {
    selected -> Instrument.Caution
    otherSelected -> Instrument.PhosphorDim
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

/**
 * One line for an aircraft that is in the cone but not the emphasised one.
 *
 * @param receded true when the user has chosen a different aircraft, in which case
 *   this one is still named — it has not gone away — but quietly.
 */
@Composable
private fun SecondaryTag(candidate: Candidate, receded: Boolean) {
    val resources = LocalResources.current
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Box(
        Modifier
            .background(Instrument.Panel, shape)
            .border(1.dp, Instrument.HairlineFaint, shape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(
            text = stringResource(
                R.string.joined_three,
                Readouts.title(candidate),
                shortType(resources, candidate),
                Readouts.distance(resources, candidate.sky.slantRangeMeters),
            ),
            style = Instrument.ReadoutSmall.copy(
                fontSize = 11.sp,
                color = if (receded) Instrument.TextSecondary.copy(alpha = 0.75f) else Instrument.TextSecondary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 168.dp),
        )
    }
}

/**
 * The tag on the aircraft the user chose: its name, in amber, on a heavy amber edge.
 *
 * The badge word is the same one the card at the bottom uses, so "the amber thing in
 * the sky" and "the amber card in my hand" are visibly the same claim about the same
 * aeroplane.
 */
@Composable
private fun SelectedTag(candidate: Candidate) {
    val resources = LocalResources.current
    val shape = RoundedCornerShape(Instrument.CornerSmall)
    Column(
        Modifier
            .background(Instrument.Panel, shape)
            .border(1.5.dp, Instrument.Caution, shape)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            text = Readouts.title(candidate),
            style = Instrument.ReadoutSmall.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Instrument.Caution,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
        Text(
            text = stringResource(
                R.string.joined_three,
                stringResource(R.string.pinned_badge).uppercase(),
                shortType(resources, candidate),
                Readouts.distance(resources, candidate.sky.slantRangeMeters),
            ),
            style = Instrument.Legend.copy(color = Instrument.Caution.copy(alpha = 0.85f)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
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
            .border(
                width = if (pinned) 1.5.dp else 1.dp,
                color = if (pinned) tint else tint.copy(alpha = 0.7f),
                shape = shape,
            )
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
            val stroke = if (pinned) 2.3.dp.toPx() else 1.6.dp.toPx()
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
            // Amber and bold when it is the chosen one, so the chevron the user is
            // meant to swing towards is the loudest thing at the edge of the picture.
            style = Instrument.ReadoutSmall.copy(
                fontSize = 11.sp,
                fontWeight = if (pinned) FontWeight.Bold else FontWeight.Normal,
                color = if (pinned) Instrument.Caution else Instrument.TextPrimary,
            ),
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

/** Bigger on purpose: the chosen aircraft is the one mark that has to be found fast. */
private val SELECTED_RING_SIZE: Dp = 40.dp
private val EDGE_INSET: Dp = 26.dp
private val PANEL_INSET: Dp = 8.dp
private val MARKER_GAP: Dp = 30.dp
private val TAG_GAP: Dp = 20.dp
private val TAG_STEP: Dp = 17.dp

/** Clear of the selected marker's halo, which reaches further than an ordinary ring. */
private val SELECTED_TAG_GAP: Dp = 27.dp
