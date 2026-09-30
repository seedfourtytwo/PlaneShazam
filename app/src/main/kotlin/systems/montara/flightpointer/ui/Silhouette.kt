package systems.montara.flightpointer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import systems.montara.flightpointer.geo.AircraftShape

/**
 * A cartoon of the aircraft, drawn where it is and pointing the way it flies.
 *
 * Most of what this app labels is a speck, or nothing at all to the naked eye —
 * especially at the wider ranges. An outline gives the eye something to match
 * against the sky, and its nose says which way to expect the speck to move.
 *
 * Deliberately a line drawing, not a picture: straight strokes, three shapes
 * ([AircraftShape]), the same instrument cyan as everything else. It is a
 * symbol for "an aeroplane of roughly this kind, going this way", and should
 * never be mistaken for a claim about what the aircraft looks like.
 *
 * Every outline is defined nose-up in a box from -1 to 1 on each axis, so a
 * rotation by the on-screen heading is all it takes to aim it.
 */
internal fun DrawScope.drawSilhouette(
    shape: AircraftShape,
    headingDegrees: Float,
    tint: Color,
    liner: Color = Instrument.Ink.copy(alpha = 0.55f),
    centre: Offset = this.center,
    radius: Float = size.minDimension / 2f,
) {
    rotate(degrees = headingDegrees, pivot = centre) {
        // Scaled here rather than with a draw transform, so the stroke keeps its
        // width in dp instead of growing with the outline.
        val scaled = Path().apply {
            addPath(outlineOf(shape))
            transform(
                Matrix().apply {
                    translate(centre.x, centre.y)
                    scale(radius, radius)
                },
            )
        }
        // A liner under the line, as the ring gets: dark over bright sky and
        // light over dark (see markColours), because a thin line alone is lost
        // against one or the other.
        drawPath(scaled, liner, style = outlineStroke(3.dp.toPx()))
        drawPath(scaled, tint, style = outlineStroke(1.4.dp.toPx()))
    }
}

private fun outlineStroke(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun outlineOf(shape: AircraftShape): Path = when (shape) {
    AircraftShape.JET -> JET
    AircraftShape.PROPELLER -> PROPELLER
    AircraftShape.HELICOPTER -> HELICOPTER
}

/** A closed outline, from the nose down the right side; the left side is its mirror. */
private fun mirrored(vararg right: Pair<Float, Float>): Path = Path().apply {
    val (noseX, noseY) = right.first()
    moveTo(noseX, noseY)
    for ((x, y) in right.drop(1)) lineTo(x, y)
    for ((x, y) in right.drop(1).reversed()) lineTo(-x, y)
    close()
}

/** Swept wings, tailplane at the back: airliners and business jets alike. */
private val JET: Path =
    mirrored(
        0f to -1f,
        0.1f to -0.8f,
        0.1f to -0.22f,
        0.95f to 0.28f,
        0.95f to 0.38f,
        0.1f to 0.12f,
        0.09f to 0.66f,
        0.4f to 0.86f,
        0.4f to 0.95f,
        0f to 0.88f,
    )

/** Straight wings well forward, a prop across the nose. */
private val PROPELLER: Path =
    mirrored(
        0f to -0.88f,
        0.12f to -0.76f,
        0.12f to -0.4f,
        1f to -0.4f,
        1f to -0.2f,
        0.12f to -0.2f,
        0.07f to 0.62f,
        0.38f to 0.66f,
        0.38f to 0.8f,
        0f to 0.8f,
    ).apply {
        moveTo(-0.34f, -0.97f)
        lineTo(0.34f, -0.97f)
    }

/** A cabin, a boom and a tail rotor, under a two-bladed rotor. */
private val HELICOPTER: Path =
    Path().apply {
        // Cabin: a squashed octagon, nose up.
        moveTo(0f, -0.62f)
        lineTo(0.2f, -0.52f)
        lineTo(0.24f, -0.25f)
        lineTo(0.16f, 0.02f)
        lineTo(-0.16f, 0.02f)
        lineTo(-0.24f, -0.25f)
        lineTo(-0.2f, -0.52f)
        close()
        // Tail boom and tail rotor.
        moveTo(0f, 0.02f)
        lineTo(0f, 0.86f)
        moveTo(-0.2f, 0.86f)
        lineTo(0.2f, 0.86f)
        // Main rotor, across the cabin.
        moveTo(-0.72f, -0.95f)
        lineTo(0.72f, 0.45f)
        moveTo(0.72f, -0.95f)
        lineTo(-0.72f, 0.45f)
    }
