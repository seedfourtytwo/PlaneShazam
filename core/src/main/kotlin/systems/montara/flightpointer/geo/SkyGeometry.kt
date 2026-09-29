package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Putting traffic where the observer would actually see it: which way to look,
 * how far above the horizon, and how far away.
 *
 * Everything here works on a spherical Earth of radius
 * [Geodesy.EARTH_RADIUS_METERS] and in ENU (East-North-Up) direction vectors
 * centred on the observer.
 *
 * Atmospheric refraction is deliberately ignored. It lifts objects near the
 * horizon by up to about half a degree, but anything that low is hidden behind
 * buildings anyway and is filtered out by [Visibility.MIN_ELEVATION_DEGREES].
 */
object SkyGeometry {
    private const val DEG_TO_RAD = Math.PI / 180.0
    private const val RAD_TO_DEG = 180.0 / Math.PI

    /**
     * Where [fix] sits in [observer]'s sky: true azimuth in [0, 360), elevation
     * above the horizon in degrees, and slant range in metres.
     *
     * The geometry is a plane triangle through the Earth's centre containing
     * both the observer and the target. Writing r0 = R + observer altitude,
     * r1 = R + target altitude and θ = d/R for the great-circle ground distance
     * d, the target's position in the observer's local frame is
     *
     *   horizontal = r1·sinθ        (along the ground bearing)
     *   vertical   = r1·cosθ - r0   (above the observer's horizontal plane)
     *
     * so elevation = atan2(vertical, horizontal) and slant range is the chord
     * √(horizontal² + vertical²).
     *
     * That vertical term is the curvature correction in exact form: expanding
     * cosθ for small θ gives r1·cosθ - r0 ≈ Δaltitude - d²/(2R), the familiar
     * "drop" of about 3.1 km at 200 km. A flat-earth atan(Δaltitude / d) has no
     * such term and badly overestimates elevation at long range.
     *
     * Directly overhead (d = 0) the azimuth is undefined; 0 is returned, and the
     * elevation is +90 (or -90 for a target directly below).
     */
    fun skyPosition(
        observer: Observer,
        fix: Fix,
    ): SkyPosition {
        val groundDistance =
            Geodesy.distanceMeters(observer.latitude, observer.longitude, fix.latitude, fix.longitude)
        val azimuth =
            Geodesy.initialBearingDegrees(observer.latitude, observer.longitude, fix.latitude, fix.longitude)

        val observerRadius = Geodesy.EARTH_RADIUS_METERS + observer.altitudeMeters
        val targetRadius = Geodesy.EARTH_RADIUS_METERS + fix.altitudeMeters
        val theta = groundDistance / Geodesy.EARTH_RADIUS_METERS

        val horizontal = targetRadius * sin(theta)
        val vertical = targetRadius * cos(theta) - observerRadius

        return SkyPosition(
            azimuthDegrees = azimuth,
            elevationDegrees = atan2(vertical, horizontal) * RAD_TO_DEG,
            slantRangeMeters = sqrt(horizontal * horizontal + vertical * vertical),
        )
    }

    /**
     * A unit vector in ENU coordinates (x = East, y = North, z = Up) pointing at
     * the given azimuth and elevation.
     *
     * x = cos(el)·sin(az), y = cos(el)·cos(az), z = sin(el) — azimuth is measured
     * clockwise from north, which is why sin lands on east and cos on north.
     */
    fun directionVector(
        azimuthDegrees: Double,
        elevationDegrees: Double,
    ): Vec3 {
        val az = azimuthDegrees * DEG_TO_RAD
        val el = elevationDegrees * DEG_TO_RAD
        val horizontal = cos(el)
        return Vec3(
            x = horizontal * sin(az),
            y = horizontal * cos(az),
            z = sin(el),
        )
    }

    /** The ENU direction the observer's phone is pointing. */
    fun pointingVector(observer: Observer): Vec3 =
        directionVector(observer.azimuthDegrees, observer.elevationDegrees)

    /**
     * The angle between two directions, in degrees.
     *
     * Uses θ = atan2(|a x b|, a·b). The obvious acos(a·b) is unusable near 0°
     * and 180°, where acos has an infinite derivative and a dot product good to
     * one part in 1e16 still yields an angle wrong by ~1e-6 of a degree. The
     * cross-product form stays accurate across the whole range because the
     * numerator carries the precision when the denominator does not.
     *
     * Magnitudes cancel, so the inputs need not be unit vectors. A zero vector
     * has no direction; 0 is returned rather than NaN.
     */
    fun angularSeparationDegrees(
        a: Vec3,
        b: Vec3,
    ): Double {
        val crossLength = (a cross b).length()
        val dot = a dot b
        if (crossLength == 0.0 && dot == 0.0) return 0.0
        return atan2(crossLength, dot) * RAD_TO_DEG
    }

    /**
     * Where [traffic] should be *now*: dead-reckon its fix forward by its own
     * age plus [secondsSinceFix], then place the result in [observer]'s sky.
     *
     * The aircraft is assumed to hold its track, ground speed and altitude for
     * the whole interval. Over the few seconds of feed latency this app deals
     * with that is a good assumption; over a minute of a turning aircraft it is
     * not, and the bubble will visibly lag.
     */
    fun project(
        traffic: Traffic,
        observer: Observer,
        secondsSinceFix: Double,
    ): SkyPosition {
        val fix = traffic.fix
        // With no track there is no direction to carry it in; the last report
        // is the best guess there is.
        val track = fix.trackDegrees ?: return skyPosition(observer, fix)
        val elapsed = fix.ageSeconds + secondsSinceFix
        val moved =
            Geodesy.advance(
                lat = fix.latitude,
                lon = fix.longitude,
                trackDegrees = track,
                groundSpeedMps = fix.groundSpeedMps,
                seconds = elapsed,
            )
        return skyPosition(observer, fix.copy(latitude = moved.latitude, longitude = moved.longitude))
    }
}
