package systems.montara.flightpointer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import kotlin.math.exp

/**
 * Where each bubble is actually drawn, as opposed to where the engine last said
 * its aircraft was.
 *
 * The two are never the same, and they must not be. A new [systems.montara.flightpointer.engine.SkyState]
 * arrives about thirty times a second, and each one is built from a compass
 * reading that wobbles by a degree or two frame to frame. Drawn literally, every
 * bubble buzzes in place — which reads as a broken app rather than as sensor
 * noise. So the drawn position chases the reported one instead of jumping to it.
 *
 * The chase is a first-order low-pass filter, the same shape of thing as a
 * needle on a damped instrument:
 *
 *     drawn += (reported - drawn) * (1 - e^(-dt / tau))
 *
 * That form is deliberate rather than the more common `drawn += error * 0.2f`:
 * the exponential makes the result depend only on elapsed time, so the motion is
 * identical whether the phone is rendering at 60, 90 or 120 Hz, and a dropped
 * frame catches up instead of stuttering. [POSITION_TIME_CONSTANT_MILLIS] is the
 * time constant — after that long, the bubble has closed about 63% of the gap,
 * and after three of them it is there.
 *
 * A bubble appearing for the first time is placed straight onto its reported
 * position; only movement is smoothed, so nothing ever glides in from a corner.
 *
 * Positions live in [MutableState] objects that the bubbles read inside their
 * `graphicsLayer` block. That keeps the per-frame movement in the draw phase:
 * the overlay recomposes when the data changes, not sixty to a hundred and
 * twenty times a second because something moved two pixels.
 */
@Stable
internal class SkyMotion(private val timeConstantMillis: Float = POSITION_TIME_CONSTANT_MILLIS) {

    private class Trace(initial: Offset) {
        val drawn: MutableState<Offset> = mutableStateOf(initial)
        var reported: Offset = initial
    }

    private val traces = LinkedHashMap<String, Trace>()

    /**
     * Point the trace for [key] at [reported] and hand back the position to draw.
     *
     * Called from composition, once per visible candidate per state update.
     * Idempotent: calling it twice with the same values changes nothing.
     */
    fun follow(key: String, reported: Offset): State<Offset> {
        val trace = traces.getOrPut(key) { Trace(reported) }
        trace.reported = reported
        return trace.drawn
    }

    /**
     * Drop traces for aircraft that are no longer on screen, so one that comes
     * back later appears where it actually is rather than sliding in from
     * wherever it was last seen.
     */
    fun forgetAllBut(keys: Set<String>) {
        traces.keys.retainAll(keys)
    }

    /** Advance every trace by [deltaMillis] of wall clock. */
    fun advance(deltaMillis: Float) {
        val factor = catchUpFactor(deltaMillis, timeConstantMillis)
        if (factor <= 0f) return
        for (trace in traces.values) {
            val drawn = trace.drawn.value
            if (drawn == trace.reported) continue
            val next = drawn + (trace.reported - drawn) * factor
            // Within a fraction of a pixel, land on the value: otherwise the
            // filter keeps invalidating the draw pass forever over nothing.
            trace.drawn.value =
                if ((trace.reported - next).getDistanceSquared() < STILL_ENOUGH_PX_SQUARED) {
                    trace.reported
                } else {
                    next
                }
        }
    }

    internal companion object {
        /** How long the bubble takes to close two thirds of the gap. Tuned by eye on a Pixel 9. */
        const val POSITION_TIME_CONSTANT_MILLIS: Float = 110f

        private const val STILL_ENOUGH_PX_SQUARED: Float = 0.1f

        /**
         * The fraction of the remaining gap to close over [deltaMillis].
         *
         * Clamped at 100 ms because a frame callback delayed by a stall — the app
         * coming back from the background, say — should make the bubble hurry, not
         * teleport, and clamped at zero so a non-advancing clock is a no-op.
         */
        fun catchUpFactor(deltaMillis: Float, timeConstantMillis: Float): Float {
            if (deltaMillis <= 0f || timeConstantMillis <= 0f) return 0f
            val delta = deltaMillis.coerceAtMost(MAX_FRAME_MILLIS)
            return 1f - exp(-delta / timeConstantMillis)
        }

        private const val MAX_FRAME_MILLIS: Float = 100f
    }
}

/** A [SkyMotion] wired to the display's frame clock for as long as it is composed. */
@Composable
internal fun rememberSkyMotion(): SkyMotion {
    val motion = remember { SkyMotion() }
    LaunchedEffect(motion) {
        var previousFrame = 0L
        while (true) {
            withFrameNanos { now ->
                val delta = if (previousFrame == 0L) 0f else (now - previousFrame) / NANOS_PER_MILLI
                previousFrame = now
                motion.advance(delta)
            }
        }
    }
    return motion
}

private const val NANOS_PER_MILLI: Float = 1_000_000f
