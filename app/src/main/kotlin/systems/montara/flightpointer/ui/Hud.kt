package systems.montara.flightpointer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import systems.montara.flightpointer.R
import systems.montara.flightpointer.engine.ObserverFix
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The instruments round the edge of the screen: which way the camera faces, how
 * far above the horizon it looks, and where the user is standing.
 *
 * They are chrome, not content, so they are drawn the way a head-up display is:
 * thin lines and small type floating on the image, no panels, nothing that takes
 * a tap. Each sits where it is least in the way — the heading along the top,
 * where the letterbox usually is; the elevation down the right edge, clear of the
 * reticle; the position in the smallest type at the very bottom. Everything that
 * floats gets a dark liner, so it survives white cloud as well as night.
 */

/**
 * A compass tape along the top edge, centred on where the camera points.
 *
 * A tape rather than a number because it shows what is either side, which is
 * what someone sweeping the sky wants: north coming in from the left as they
 * turn. Hidden when the camera faces the zenith, where there is no heading to
 * show — the elevation scale says 90 instead.
 */
@Composable
internal fun HeadingTape(
    azimuthDegrees: Double?,
    modifier: Modifier = Modifier,
    backgroundLuminance: Float? = null,
) {
    if (azimuthDegrees == null) return
    val resources = LocalResources.current
    val measurer = rememberTextMeasurer()
    val colours = hudColours(backgroundLuminance)
    val readout = Readouts.degreesText(resources, azimuthDegrees)
    val labelStyle = colours.label
    val readoutStyle = colours.readout
    val description = stringResource(
        R.string.cd_heading_tape,
        Readouts.cardinal(resources, azimuthDegrees),
        readout,
    )
    Canvas(
        modifier
            .width(TAPE_WIDTH)
            .height(TAPE_HEIGHT)
            .semanticsLabel(description),
    ) {
        val centreX = size.width / 2f
        val pxPerDegree = size.width / (2f * TAPE_SPAN_DEGREES)
        val tickTop = 14.dp.toPx()

        val first = ceil((azimuthDegrees - TAPE_SPAN_DEGREES) / TICK_DEGREES).toInt() * TICK_DEGREES
        var degree = first
        while (degree <= azimuthDegrees + TAPE_SPAN_DEGREES) {
            val offset = (degree - azimuthDegrees).toFloat()
            val x = centreX + offset * pxPerDegree
            // Fade towards the ends, so the tape has no hard edge to draw the eye.
            val fade = (1f - (abs(offset) / TAPE_SPAN_DEGREES.toFloat()).let { it * it }).coerceIn(0f, 1f)
            val bearing = Math.floorMod(degree, 360)
            val length = when {
                bearing % 45 == 0 -> 9.dp.toPx()
                bearing % 15 == 0 -> 6.dp.toPx()
                else -> 3.5.dp.toPx()
            }
            hudLine(colours, Offset(x, tickTop), Offset(x, tickTop + length), fade)
            if (bearing % 45 == 0) {
                val label = measurer.measure(
                    Readouts.cardinalShort(resources, bearing.toDouble()),
                    labelStyle.copy(color = labelStyle.color.copy(alpha = fade)),
                )
                drawText(label, topLeft = Offset(x - label.size.width / 2f, 0f))
            }
            degree += TICK_DEGREES
        }

        // The index: a caret under the tape and the exact bearing beneath it.
        val caretTop = tickTop + 11.dp.toPx()
        val caret = Path().apply {
            moveTo(centreX, caretTop)
            lineTo(centreX - 4.dp.toPx(), caretTop + 5.dp.toPx())
            lineTo(centreX + 4.dp.toPx(), caretTop + 5.dp.toPx())
            close()
        }
        drawPath(caret, colours.liner)
        drawPath(caret, colours.accent)
        val value = measurer.measure(readout, readoutStyle)
        drawText(value, topLeft = Offset(centreX - value.size.width / 2f, caretTop + 6.dp.toPx()))
    }
}

/**
 * How far above the horizon the camera looks, as a short scale on the right
 * edge from just below the horizon to straight up.
 *
 * Worth having because the app ignores everything below [floorDegrees] — ten
 * degrees at the default range — and the floor is marked in amber: a user
 * pointing at the rooftops and seeing nothing can tell at a glance that they
 * are aiming too low.
 */
@Composable
internal fun ElevationScale(
    elevationDegrees: Double?,
    floorDegrees: Double,
    modifier: Modifier = Modifier,
    backgroundLuminance: Float? = null,
) {
    if (elevationDegrees == null) return
    val resources = LocalResources.current
    val measurer = rememberTextMeasurer()
    val colours = hudColours(backgroundLuminance)
    val value = elevationDegrees.roundToInt()
    val readout = resources.getString(R.string.value_degrees, value.toString())
    Column(
        modifier.semanticsLabel(stringResource(R.string.cd_elevation_scale, readout)),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            text = stringResource(R.string.hud_elevation).uppercase(),
            style = colours.label,
        )
        Text(text = readout, style = colours.readout)
        Canvas(Modifier.size(width = SCALE_WIDTH, height = SCALE_HEIGHT)) {
            val lineX = size.width - 2.dp.toPx()
            fun yOf(degrees: Double): Float {
                val t = ((degrees - SCALE_BOTTOM) / (SCALE_TOP - SCALE_BOTTOM)).coerceIn(0.0, 1.0)
                return size.height * (1f - t.toFloat())
            }
            hudLine(colours, Offset(lineX, yOf(SCALE_BOTTOM)), Offset(lineX, yOf(SCALE_TOP)), 0.6f)
            for (mark in 0..90 step 10) {
                val y = yOf(mark.toDouble())
                val major = mark % 30 == 0
                val length = if (major) 8.dp.toPx() else 4.dp.toPx()
                hudLine(colours, Offset(lineX - length, y), Offset(lineX, y), if (major) 1f else 0.6f)
                if (major) {
                    val label = measurer.measure(mark.toString(), colours.label)
                    drawText(
                        label,
                        topLeft = Offset(lineX - length - 3.dp.toPx() - label.size.width, y - label.size.height / 2f),
                    )
                }
            }
            // The app's own floor, marked so "too low" is visible, not just known.
            val floorY = yOf(floorDegrees)
            drawLine(
                Instrument.Caution.copy(alpha = 0.7f),
                Offset(lineX - 3.dp.toPx(), floorY),
                Offset(lineX, floorY),
                2.dp.toPx(),
            )

            // Where the camera is: a bright bar across the scale.
            val y = yOf(elevationDegrees)
            val from = Offset(lineX - 14.dp.toPx(), y)
            val to = Offset(lineX + 1.dp.toPx(), y)
            drawLine(colours.liner, from, to, 4.dp.toPx(), StrokeCap.Round)
            drawLine(colours.accent, from, to, 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

/**
 * Where the user is standing, in one line of the smallest type on the screen:
 * latitude, longitude, how good the fix is, and height above sea level.
 */
@Composable
internal fun PositionLine(
    fix: ObserverFix?,
    modifier: Modifier = Modifier,
    backgroundLuminance: Float? = null,
) {
    if (fix == null) return
    val resources = LocalResources.current
    val parts = buildList {
        add(Readouts.latitude(resources, fix.latitude))
        add(Readouts.longitude(resources, fix.longitude))
        fix.horizontalAccuracyMeters?.let { add(Readouts.accuracy(resources, it)) }
        add(resources.getString(R.string.hud_altitude, Readouts.groundAltitude(resources, fix.altitudeMeters)))
    }
    val text = parts.joinToString(SEPARATOR)
    Text(
        text = text,
        style = hudColours(backgroundLuminance).label.copy(textAlign = TextAlign.Center),
        maxLines = 1,
        modifier = modifier.semanticsLabel(stringResource(R.string.cd_position, text)),
    )
}

/** A floating line: a liner, then the line itself. */
private fun DrawScope.hudLine(colours: HudColours, start: Offset, end: Offset, alpha: Float) {
    drawLine(colours.liner.copy(alpha = colours.liner.alpha * alpha), start, end, 3.dp.toPx(), StrokeCap.Round)
    drawLine(colours.ink.copy(alpha = colours.ink.alpha * alpha), start, end, 1.2.dp.toPx(), StrokeCap.Round)
}

/**
 * What the instruments are drawn in: [ink] for lines and labels, [accent] for
 * the live values, [liner] under all of it.
 */
internal class HudColours(val ink: Color, val accent: Color, val liner: Color) {
    val label: TextStyle = Instrument.Legend.copy(color = ink, shadow = Shadow(liner, Offset(0f, 1f), 5f))
    val readout: TextStyle = Instrument.ReadoutSmall.copy(
        fontSize = 12.sp,
        color = accent,
        shadow = Shadow(liner, Offset(0f, 1f), 5f),
    )
}

/**
 * The instruments' colours for a background this bright (null: not over the
 * camera image, or not measured — which means the dark letterbox or night).
 *
 * The same rule as the aircraft marks ([markColours]): light on a dark liner
 * over the dark, deep on a light liner over bright sky. Without it the
 * elevation scale, which sits over the image, vanishes into a clear sky.
 */
internal fun hudColours(backgroundLuminance: Float?): HudColours {
    val accent = markColours(Instrument.Phosphor, backgroundLuminance)
    val ink = markColours(Instrument.TextPrimary, backgroundLuminance)
    return HudColours(ink = ink.line.copy(alpha = 0.9f), accent = accent.line, liner = ink.liner)
}

private const val SEPARATOR = "  ·  "

private val TAPE_WIDTH: Dp = 240.dp
private val TAPE_HEIGHT: Dp = 46.dp

/** Degrees either side of the centre the tape shows. */
private const val TAPE_SPAN_DEGREES: Double = 40.0
private const val TICK_DEGREES: Int = 5

private val SCALE_WIDTH: Dp = 34.dp
private val SCALE_HEIGHT: Dp = 120.dp
private const val SCALE_BOTTOM: Double = -10.0
private const val SCALE_TOP: Double = 90.0
