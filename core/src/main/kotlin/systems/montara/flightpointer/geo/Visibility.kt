package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import kotlin.math.atan

/**
 * Deciding which traffic is worth putting on screen.
 *
 * Two questions, in order: could a person actually see this thing, and is the
 * phone pointed anywhere near it. The thresholds are constants here rather than
 * literals in the filter, so they are easy to find and to tune.
 *
 * "Could a person see it" is a question about **angular size**, not distance. The
 * first field test showed a Cessna 525 at 33 km — correct data, invisible
 * aircraft, because 13 m at 33 km is 1.4 arcminutes, at or below what an eye can
 * resolve. Distance alone cannot tell an airliner from a business jet, so the
 * rule is now length over range; see [MIN_ANGULAR_SIZE_ARCMINUTES] and
 * [AircraftSize].
 */
object Visibility {
    /**
     * How wide a circle of sky to ask the feed about, in nautical miles.
     *
     * Larger than [MAX_SLANT_RANGE_METERS] (25 NM is about 46 km) so that an
     * aircraft is already being tracked by the time it comes close enough to
     * show, instead of popping into existence mid-screen.
     */
    const val QUERY_RADIUS_NM: Double = 25.0

    /**
     * How big an aircraft has to look before a bubble is drawn on it, in
     * arcminutes (a sixtieth of a degree; the full moon is about 30 of them).
     *
     * A good eye resolves about 1 arcminute under high contrast, so 1 is the
     * absolute floor. Picking out a speck moving against a bright sky — often
     * hazy, often into the sun — needs better than the bare limit, so the
     * default is twice it. That is a judgement, not a measurement, which is why
     * it is one number in one place: tune it against real sightings. Lower it if
     * aircraft you can plainly see are being hidden; raise it if bubbles keep
     * appearing on empty sky.
     *
     * For scale, at 2 arcminutes: an A320 (37.6 m) qualifies out to about 65 km,
     * so [MAX_SLANT_RANGE_METERS] is what stops it; a Citation CJ1 (13.0 m) out
     * to about 22 km; a light twin helicopter (10.2 m) out to about 17 km.
     */
    const val MIN_ANGULAR_SIZE_ARCMINUTES: Double = 2.0

    /**
     * Absolute backstop on range, whatever the angular size rule says.
     *
     * [MIN_ANGULAR_SIZE_ARCMINUTES] is the real cut-off now, but it has no upper
     * bound: a big enough airframe would qualify at any distance, and at 60 km
     * an aircraft is behind ten times more haze than the length calculation
     * knows about, and near enough to the horizon that the atmosphere has
     * flattened it into the murk. This also keeps the display inside the circle
     * the feed was asked about ([QUERY_RADIUS_NM], about 46 km), so nothing can
     * be drawn that the next poll might not return.
     */
    const val MAX_SLANT_RANGE_METERS: Double = 40_000.0

    /**
     * Below this angle above the horizon you are looking at rooftops and trees,
     * not sky. It also keeps out the long-range traffic that curvature has
     * already pushed towards the horizon.
     */
    const val MIN_ELEVATION_DEGREES: Double = 10.0

    /**
     * Hard cap on how many candidates are kept. Purely a performance guard: each
     * one costs a projection and a view every frame, and no user can read more
     * than a handful of overlapping bubbles anyway.
     */
    const val MAX_TRACKED: Int = 24

    /**
     * How big something [lengthMeters] long looks at [slantRangeMeters], in
     * arcminutes.
     *
     * Length, not wingspan: an aircraft seen from the ground is usually somewhere
     * between the two, and length is the dimension that is published for every
     * type. The exact arctangent rather than the small-angle approximation —
     * they agree to nine figures at these angles, but the arctangent cannot go
     * wrong when the range is small.
     */
    fun angularSizeArcminutes(lengthMeters: Double, slantRangeMeters: Double): Double =
        atan(lengthMeters / slantRangeMeters) * RADIANS_TO_ARCMINUTES

    /**
     * High enough above the horizon, big enough to see, and inside the backstop.
     *
     * Needs the [aircraft] as well as where it is, because how big it looks
     * depends on which airframe it is; [AircraftSize] turns the type code into a
     * length.
     */
    fun isWorthShowing(aircraft: Aircraft, sky: SkyPosition, range: ViewRange = ViewRange.DEFAULT): Boolean =
        isWorthShowing(
            sky,
            angularSizeArcminutes(AircraftSize.lengthMeters(aircraft), sky.slantRangeMeters),
            range,
        )

    /**
     * The same rule, for a caller that has already worked out the angular size.
     *
     * The thresholds come from [range]; with the default they are the constants
     * above. A wider range drops the size rule altogether, because it is no
     * longer answering "could you see it".
     */
    private fun isWorthShowing(sky: SkyPosition, angularSizeArcminutes: Double, range: ViewRange): Boolean =
        sky.elevationDegrees >= range.minElevationDegrees &&
            sky.slantRangeMeters <= range.maxSlantRangeMeters &&
            (!range.requireVisibleSize || angularSizeArcminutes >= MIN_ANGULAR_SIZE_ARCMINUTES)

    /**
     * Everything in [traffic] that is worth showing and lies within
     * [coneHalfAngleDegrees] of where the phone is pointed, nearest the centre
     * of the cone first, capped at [MAX_TRACKED].
     *
     * Each fix is dead-reckoned forward by its own age plus [secondsSinceFix]
     * before being placed in the sky; see [SkyGeometry.project].
     *
     * The default cone of 12 degrees is a little wider than a typical phone
     * camera's vertical half-FOV, so a plane the user can see at the edge of the
     * preview is still a candidate. Widen it if the compass proves noisy.
     *
     * [range] decides how far out, and how low, counts as worth showing.
     */
    fun candidates(
        traffic: List<Traffic>,
        observer: Observer,
        secondsSinceFix: Double,
        coneHalfAngleDegrees: Double = 12.0,
        range: ViewRange = ViewRange.DEFAULT,
    ): List<Candidate> {
        if (traffic.isEmpty()) return emptyList()
        val pointing = SkyGeometry.pointingVector(observer)
        return traffic
            .asSequence()
            .map { it to SkyGeometry.project(it, observer, secondsSinceFix) }
            .mapNotNull { (item, sky) ->
                val arcminutes =
                    angularSizeArcminutes(AircraftSize.lengthMeters(item.aircraft), sky.slantRangeMeters)
                if (!isWorthShowing(sky, arcminutes, range)) return@mapNotNull null
                val direction = SkyGeometry.directionVector(sky.azimuthDegrees, sky.elevationDegrees)
                Candidate(
                    traffic = item,
                    sky = sky,
                    separationDegrees = SkyGeometry.angularSeparationDegrees(pointing, direction),
                    angularSizeArcminutes = arcminutes,
                )
            }
            .filter { it.separationDegrees <= coneHalfAngleDegrees }
            .sortedBy { it.separationDegrees }
            .take(MAX_TRACKED)
            .toList()
    }

    /** Radians to arcminutes: 180/pi degrees, times 60. */
    private const val RADIANS_TO_ARCMINUTES: Double = 180.0 * 60.0 / Math.PI
}
