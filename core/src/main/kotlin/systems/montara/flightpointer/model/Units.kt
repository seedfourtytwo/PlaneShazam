package systems.montara.flightpointer.model

/**
 * Conversions used only at the edges: parsing the feed in, and formatting for
 * display out. The core carries SI and nothing else.
 */
object Units {
    const val METERS_PER_FOOT: Double = 0.3048
    const val METERS_PER_NAUTICAL_MILE: Double = 1852.0
    const val MPS_PER_KNOT: Double = 0.514444
    const val MPS_PER_FOOT_PER_MINUTE: Double = METERS_PER_FOOT / 60.0

    fun feetToMeters(feet: Double): Double = feet * METERS_PER_FOOT

    fun metersToFeet(meters: Double): Double = meters / METERS_PER_FOOT

    fun knotsToMps(knots: Double): Double = knots * MPS_PER_KNOT

    fun mpsToKmh(mps: Double): Double = mps * 3.6

    fun nauticalMilesToMeters(nm: Double): Double = nm * METERS_PER_NAUTICAL_MILE

    fun metersToNauticalMiles(meters: Double): Double = meters / METERS_PER_NAUTICAL_MILE

    fun feetPerMinuteToMps(fpm: Double): Double = fpm * MPS_PER_FOOT_PER_MINUTE
}
