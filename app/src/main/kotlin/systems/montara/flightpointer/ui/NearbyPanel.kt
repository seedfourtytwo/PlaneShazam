package systems.montara.flightpointer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.SkyState
import systems.montara.flightpointer.engine.SkyStatus
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex

/**
 * The heading for empty sky: how many aircraft are around, and which way to turn for
 * the one the user cares about.
 *
 * The first field test replaced what used to be here, and the report is worth
 * keeping: "it says 3, the arrow pointing does not really move when I move and I
 * can't differentiate the 3." Both halves of that were the same mistake. The panel
 * showed one *true* bearing on a north-up rose, which is a fact about the world and
 * therefore sits still however the user turns; and it collapsed three aircraft into
 * a single number with a single arrow, so there was no way to know which of the
 * three the arrow was about, or to choose one.
 *
 * So: the count is a heading, every direction is relative to where the phone is
 * pointed right now — [SkyState.pointingAzimuthDegrees] is what makes that possible —
 * and the aircraft themselves are rows in [AircraftListPanel] underneath, which is
 * one list shared with the tracking state rather than a second one built here.
 */
@Composable
internal fun NothingInViewStrip(
    status: SkyStatus.NothingInView,
    nearby: List<Candidate>,
    pinned: IcaoHex?,
    pointingAzimuthDegrees: Double?,
    modifier: Modifier = Modifier,
) {
    val resources = LocalResources.current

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
            stringResource(R.string.nothing_body_empty)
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

    StatusStrip(
        modifier = modifier,
        title = if (status.nearbyCount > 0) {
            pluralStringResource(R.plurals.nearby_count, status.nearbyCount, status.nearbyCount)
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
}

/**
 * Which way an aircraft lies, in whichever of the two honest forms the state
 * supports.
 *
 * They are genuinely different things and must never be drawn on the same dial: a
 * [Turn] is measured from where the camera points and moves when the user does, a
 * [Compass] bearing is measured from true north and does not.
 */
internal sealed interface Direction {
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
internal fun direction(bearingDegrees: Double, pointingAzimuthDegrees: Double?): Direction =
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

private val DIAL_SIZE: Dp = 54.dp
