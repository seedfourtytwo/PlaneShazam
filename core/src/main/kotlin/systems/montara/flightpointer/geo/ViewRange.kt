package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Units

/**
 * How far out to look.
 *
 * The default answers "what can I actually see up there", which is what the app
 * is for. The wider settings answer a different question — "is there anything
 * over that way at all" — and so they drop the eyesight rule
 * ([Visibility.MIN_ANGULAR_SIZE_ARCMINUTES]) and let the horizon come lower.
 * An aircraft at 120 km is a direction to look in, not a speck to spot; saying
 * otherwise would be a claim the app cannot back.
 *
 * The minimum elevation has to come down with the range or the range is a lie:
 * an airliner cruising at 11 km sits about 7° above the horizon at 80 km and
 * about 3° at 150 km, once the Earth's curvature has taken its share. At the
 * default 10° neither would ever appear, whatever the range said.
 *
 * @param maxSlantRangeMeters nothing further than this is shown
 * @param minElevationDegrees nothing lower than this above the horizon is shown
 * @param requireVisibleSize whether the angular-size rule applies
 * @param queryRadiusMeters how wide a circle to ask the feed about: a margin
 *   beyond [maxSlantRangeMeters], so an aircraft is already being tracked by the
 *   time it comes into range instead of popping into existence mid-screen. The
 *   margin must stay wider than the engine's re-poll distance.
 */
enum class ViewRange(
    val maxSlantRangeMeters: Double,
    val minElevationDegrees: Double,
    val requireVisibleSize: Boolean,
    val queryRadiusMeters: Double,
) {
    /** What a person could plausibly see. The app's original, and still its default. */
    VISIBLE(
        maxSlantRangeMeters = Visibility.MAX_SLANT_RANGE_METERS,
        minElevationDegrees = Visibility.MIN_ELEVATION_DEGREES,
        requireVisibleSize = true,
        queryRadiusMeters = Units.nauticalMilesToMeters(Visibility.QUERY_RADIUS_NM),
    ),

    /** Twice as far, whether or not it can be seen: something to turn towards. */
    WIDE(
        maxSlantRangeMeters = 80_000.0,
        minElevationDegrees = 3.0,
        requireVisibleSize = false,
        queryRadiusMeters = 86_000.0,
    ),

    /** As far as it is useful to point: beyond this everything sits on the horizon. */
    FAR(
        maxSlantRangeMeters = 150_000.0,
        minElevationDegrees = 1.5,
        requireVisibleSize = false,
        queryRadiusMeters = 156_000.0,
    ),
    ;

    companion object {
        val DEFAULT: ViewRange = VISIBLE
    }
}
