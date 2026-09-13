package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic

/**
 * Deciding which traffic is worth putting on screen.
 *
 * Two questions, in order: could a person actually see this thing, and is the
 * phone pointed anywhere near it. The thresholds are constants here rather than
 * literals in the filter, so they are easy to find and to tune.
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
     * Beyond this, an airliner is smaller than the naked eye can resolve.
     *
     * An A320 is about 37 m long; 37 m at 40 km subtends 37/40000 radians, which
     * is roughly 3 arcminutes — about three times the ~1 arcminute resolution of
     * good human vision. Past that it is a dot at best, and labelling a dot the
     * user cannot see is worse than showing nothing.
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

    /** Close enough and high enough that a person could actually pick it out. */
    fun isWorthShowing(sky: SkyPosition): Boolean =
        sky.elevationDegrees >= MIN_ELEVATION_DEGREES && sky.slantRangeMeters <= MAX_SLANT_RANGE_METERS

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
     */
    fun candidates(
        traffic: List<Traffic>,
        observer: Observer,
        secondsSinceFix: Double,
        coneHalfAngleDegrees: Double = 12.0,
    ): List<Candidate> {
        if (traffic.isEmpty()) return emptyList()
        val pointing = SkyGeometry.pointingVector(observer)
        return traffic
            .asSequence()
            .map { it to SkyGeometry.project(it, observer, secondsSinceFix) }
            .filter { (_, sky) -> isWorthShowing(sky) }
            .map { (item, sky) ->
                val direction = SkyGeometry.directionVector(sky.azimuthDegrees, sky.elevationDegrees)
                Candidate(
                    traffic = item,
                    sky = sky,
                    separationDegrees = SkyGeometry.angularSeparationDegrees(pointing, direction),
                )
            }
            .filter { it.separationDegrees <= coneHalfAngleDegrees }
            .sortedBy { it.separationDegrees }
            .take(MAX_TRACKED)
            .toList()
    }
}
