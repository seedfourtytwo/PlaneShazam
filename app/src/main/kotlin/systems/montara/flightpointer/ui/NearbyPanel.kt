package systems.montara.flightpointer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.engine.SkyStatus
import systems.montara.flightpointer.geo.ViewRange
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex

/**
 * The panel for empty sky: how many aircraft are around, and which way to turn for
 * each one of them.
 *
 * The first field test replaced what used to be here, and the report is worth
 * keeping: "it says 3, the arrow pointing does not really move when I move and I
 * can't differentiate the 3." Both halves of that were the same mistake. The panel
 * showed one *true* bearing on a north-up rose, which is a fact about the world and
 * therefore sits still however the user turns; and it collapsed three aircraft into
 * a single number with a single arrow, so there was no way to know which of the
 * three the arrow was about, or to choose one.
 *
 * So: the count is a heading, the aircraft are rows, and every direction is
 * relative to where the phone is pointed right now — [SkyState.pointingAzimuthDegrees]
 * is what makes that possible. An arrow that moves when the user moves is the whole
 * point of an arrow.
 */
@Composable
internal fun NothingInViewStrip(
    status: SkyStatus.NothingInView,
    nearby: List<Candidate>,
    pinned: IcaoHex?,
    pointingAzimuthDegrees: Double?,
    onTapAircraft: (IcaoHex) -> Unit,
    modifier: Modifier = Modifier,
    range: ViewRange = ViewRange.DEFAULT,
) {
    val resources = LocalResources.current
    // Every count and every "nothing" carries its radius: "nothing within range"
    // left the user to guess what the range was, and so whether it was worth
    // looking further.
    val reach = Readouts.rangeLimit(resources, range)

    // The engine has already sorted `nearby` by how far off-axis each aircraft is,
    // which is exactly "how far you must turn to see it", so the first entry is the
    // nearest turn and the list order is the order to show. Sorting it again by
    // distance would put an aircraft behind the user above one just off the edge of
    // the screen. The status carries the same bearing, and is the fallback only so
    // that a count without a list still says something.
    // The big arrow follows the aircraft the user chose, if they chose one.
    //
    // Pointing it at whatever happens to be nearest while a different aircraft is
    // selected below makes the arrow contradict the selection — the user turns to
    // follow it and finds the wrong aeroplane. A selection beats a default.
    val chosen = nearby.firstOrNull { it.traffic.aircraft.hex == pinned }
    val target = chosen ?: nearby.firstOrNull()
    val targetLabel = target?.let { Readouts.title(it) }
    val headingBearing = target?.sky?.azimuthDegrees ?: status.nearestBearingDegrees
    val nearestDirection = headingBearing?.let { direction(it, pointingAzimuthDegrees) }

    val body = when (nearestDirection) {
        null -> if (status.nearbyCount > 0) {
            stringResource(R.string.nothing_no_bearing)
        } else {
            emptySkyBody(range, reach)
        }

        is Direction.Turn -> if (chosen != null && targetLabel != null) {
            stringResource(
                R.string.nothing_pinned_turn,
                targetLabel,
                Readouts.turnWords(resources, nearestDirection.degrees),
            )
        } else {
            stringResource(
                R.string.nothing_nearest_turn,
                Readouts.turnWords(resources, nearestDirection.degrees),
            )
        }

        // No turn can be stated, so the honest thing is the compass bearing this
        // panel has always shown, on the north-up dial that matches it.
        is Direction.Compass -> stringResource(
            R.string.joined_two,
            if (chosen != null && targetLabel != null) {
                stringResource(
                    R.string.nothing_pinned_compass,
                    targetLabel,
                    Readouts.cardinal(resources, nearestDirection.degrees),
                )
            } else {
                stringResource(R.string.nothing_nearest, Readouts.cardinal(resources, nearestDirection.degrees))
            },
            stringResource(R.string.nothing_bearing, Readouts.degreesText(resources, nearestDirection.degrees)),
        )
    }

    val shown = nearby.take(MAX_ROWS)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusStrip(
            title = if (status.nearbyCount > 0) {
                pluralStringResource(R.plurals.nearby_count, status.nearbyCount, status.nearbyCount, reach)
            } else {
                stringResource(R.string.nothing_title)
            },
            body = body,
            accent = Instrument.Phosphor,
            trailing = nearestDirection?.let {
                {
                    when (it) {
                        // Amber when it is following the selected aircraft, so the
                        // arrow and the highlighted row read as the same thing.
                        is Direction.Turn -> RelativeArrow(
                            turnDegrees = it.degrees,
                            size = DIAL_SIZE,
                            tint = if (chosen != null) Instrument.Caution else Instrument.Phosphor,
                            description = if (chosen != null && targetLabel != null) {
                                stringResource(
                                    R.string.cd_relative_arrow_pinned,
                                    targetLabel,
                                    Readouts.turnWords(resources, it.degrees),
                                )
                            } else {
                                stringResource(
                                    R.string.cd_relative_arrow,
                                    Readouts.turnWords(resources, it.degrees),
                                )
                            },
                        )

                        is Direction.Compass -> BearingDial(degrees = it.degrees, size = DIAL_SIZE)
                    }
                }
            },
        )
        if (shown.isNotEmpty()) {
            InstrumentPanel(
                modifier = Modifier.fillMaxWidth(),
                accent = Instrument.HairlineFaint,
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 7.dp),
            ) {
                Column {
                    // Said once, above the rows, rather than on each of them: it is
                    // a fact about the phone's attitude, not about any aircraft.
                    if (pointingAzimuthDegrees == null) {
                        Text(
                            text = stringResource(R.string.nearby_compass_only),
                            style = Instrument.Body.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                    }
                    shown.forEachIndexed { index, candidate ->
                        // A hairline between rows, so four of them read as four
                        // things to choose from rather than as a paragraph.
                        if (index > 0) Hairline()
                        NearbyRow(
                            candidate = candidate,
                            direction = direction(candidate.sky.azimuthDegrees, pointingAzimuthDegrees),
                            pinned = candidate.hex == pinned,
                            onTap = { onTapAircraft(candidate.hex) },
                        )
                    }
                    // The rest are further round still, so they are the ones the
                    // user is least likely to turn to. A count of them beats four
                    // more rows pushing the camera off the screen.
                    val hidden = nearby.size - shown.size
                    if (hidden > 0) {
                        Text(
                            text = pluralStringResource(R.plurals.nearby_more, hidden, hidden),
                            style = Instrument.ReadoutSmall.copy(
                                fontSize = 11.sp,
                                color = Instrument.TextSecondary,
                            ),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * What to say when the sky is empty out to [range].
 *
 * The default range counts only what is big enough to see, so it says that
 * rather than claiming nothing is up there at all — and it points at the way to
 * look further, since that is the obvious next question. The widest range has
 * nowhere further to point.
 */
@Composable
private fun emptySkyBody(range: ViewRange, reach: String): String {
    val fact = if (range.requireVisibleSize) {
        stringResource(R.string.nothing_body_empty_visible, reach)
    } else {
        stringResource(R.string.nothing_body_empty_any, reach)
    }
    return if (range == ViewRange.entries.last()) {
        fact
    } else {
        stringResource(R.string.joined_sentences, fact, stringResource(R.string.nothing_widen_hint))
    }
}

/**
 * One aircraft, told apart from the others and choosable.
 *
 * Two lines because one could not carry it: the top line is what to call this
 * aircraft and how far away it is, the bottom line is what it is and which way to
 * turn. Tapping pins it, which is what makes the list useful — pin the one you
 * want, then turn until its bubble appears, with the card on screen to confirm it
 * is the same aircraft.
 */
@Composable
private fun NearbyRow(
    candidate: Candidate,
    direction: Direction,
    pinned: Boolean,
    onTap: () -> Unit,
) {
    val resources = LocalResources.current
    val interactions = remember { MutableInteractionSource() }
    val tint = if (pinned) Instrument.Caution else Instrument.Phosphor
    val label = Readouts.title(candidate)
    val distance = Readouts.distance(resources, candidate.sky.slantRangeMeters)
    val heading = when (direction) {
        is Direction.Turn -> Readouts.turnWords(resources, direction.degrees)
        is Direction.Compass -> resources.getString(
            R.string.nearby_bearing,
            Readouts.cardinal(resources, direction.degrees),
            Readouts.degreesText(resources, direction.degrees),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickableNoRipple(interactions, Role.Button, onTap)
            .padding(vertical = 5.dp)
            .semanticsLabel(
                resources.getString(R.string.cd_nearby_row, label, distance, heading) + ", " +
                    resources.getString(if (pinned) R.string.tap_to_unpin else R.string.tap_to_pin),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // No dial at all in the compass case: four north-up roses in a column would
        // be four decorations, and the words above them already say why there is no
        // arrow to draw.
        if (direction is Direction.Turn) {
            RelativeArrow(turnDegrees = direction.degrees, size = ROW_DIAL_SIZE, tint = tint)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = label,
                style = Instrument.ReadoutSmall.copy(color = tint),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.joined_two, shortType(resources, candidate), heading),
                style = Instrument.ReadoutSmall.copy(
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = Instrument.TextSecondary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = distance,
            style = Instrument.ReadoutSmall.copy(color = Instrument.TextSecondary),
            maxLines = 1,
        )
    }
}

/**
 * Which way an aircraft lies, in whichever of the two honest forms the state
 * supports.
 *
 * They are genuinely different things and must never be drawn on the same dial: a
 * [Turn] is measured from where the camera points and moves when the user does, a
 * [Compass] bearing is measured from true north and does not.
 */
private sealed interface Direction {
    /** Degrees to turn: negative left, positive right. */
    data class Turn(val degrees: Double) : Direction

    /** True bearing, for when the phone cannot say where it is aimed. */
    data class Compass(val degrees: Double) : Direction
}

/**
 * Null [pointingAzimuthDegrees] means the phone is aimed so near the zenith that
 * its own azimuth is meaningless — which is exactly the attitude this app is held
 * in — so there is no turn to compute and the panel says so instead of inventing
 * one.
 */
private fun direction(bearingDegrees: Double, pointingAzimuthDegrees: Double?): Direction =
    if (pointingAzimuthDegrees == null) {
        Direction.Compass(bearingDegrees)
    } else {
        Direction.Turn(Readouts.relativeTurn(bearingDegrees, pointingAzimuthDegrees))
    }

/**
 * Which way to turn, phone-up: straight up on the dial is wherever the camera is
 * already pointed, so the needle swings as the user turns and stands upright when
 * they are facing the aircraft.
 *
 * @param description spoken label. Left null inside a row, where the row itself is
 *   the tap target and already says all of this in words.
 */
@Composable
internal fun RelativeArrow(
    turnDegrees: Double,
    size: Dp,
    modifier: Modifier = Modifier,
    tint: Color = Instrument.Phosphor,
    description: String? = null,
) {
    Canvas(
        modifier
            .size(size)
            .let { if (description == null) it else it.semanticsLabel(description) },
    ) {
        val radius = this.size.minDimension / 2f - 1.dp.toPx()
        val centre = this.size.center
        drawCircle(
            color = Instrument.HairlineFaint,
            radius = radius,
            center = centre,
            style = Stroke(width = 1.dp.toPx()),
        )
        // The notch at the top is "the way you are facing now". Without it a needle
        // pointing straight up looks like a dial that has failed to move.
        drawLine(
            color = tint.copy(alpha = 0.7f),
            start = centre - Offset(0f, radius),
            end = centre - Offset(0f, radius * 0.7f),
            strokeWidth = 1.dp.toPx(),
        )
        // Quarter marks, so a needle lying flat reads as "square to your shoulder".
        for (side in intArrayOf(-1, 1)) {
            drawLine(
                color = Instrument.HairlineFaint,
                start = centre + Offset(side * radius, 0f),
                end = centre + Offset(side * radius * 0.8f, 0f),
                strokeWidth = 1.dp.toPx(),
            )
        }
        drawPointer(centre, radius, turnDegrees.toFloat(), tint)
    }
}

/**
 * Which way to turn, north-up, with a long needle.
 *
 * Kept for one case only: [SkyState.pointingAzimuthDegrees] is null, the phone is
 * aimed at the zenith, and a relative arrow would be an arrow pointing somewhere
 * the app cannot know. A north-up rose plus the bearing spelled out is then what
 * the data actually supports — which is also why it is never the whole answer, and
 * why the rows beside it say in words that these are bearings and not turns.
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
        drawPointer(centre, radius, degrees.toFloat(), Instrument.Phosphor)
    }
}

/** The needle both dials share: a stem from the centre and an arrowhead on the end. */
private fun DrawScope.drawPointer(centre: Offset, radius: Float, degrees: Float, tint: Color) {
    rotate(degrees = degrees, pivot = centre) {
        val tip = centre - Offset(0f, radius * 0.82f)
        val stroke = 2.dp.toPx()
        drawLine(tint, centre, tip, stroke, StrokeCap.Round)
        drawLine(tint, tip, tip + Offset(-radius * 0.26f, radius * 0.3f), stroke, StrokeCap.Round)
        drawLine(tint, tip, tip + Offset(radius * 0.26f, radius * 0.3f), stroke, StrokeCap.Round)
        drawCircle(tint, radius = 1.5.dp.toPx(), center = centre)
    }
}

/**
 * How many rows before the list stops being a help.
 *
 * Four leaves the camera visible on the shortest supported screen, and the ones cut
 * are by definition the furthest round — the aircraft a user is least likely to
 * turn towards.
 */
private const val MAX_ROWS: Int = 4

private val DIAL_SIZE: Dp = 54.dp
private val ROW_DIAL_SIZE: Dp = 26.dp
