package systems.montara.flightpointer.geo

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the Earth's surface, in degrees. */
data class LatLon(val latitude: Double, val longitude: Double)

/**
 * Spherical-Earth geometry: how far apart two points are, which way one lies
 * from the other, and where something travelling on a constant track ends up.
 *
 * A sphere, not an ellipsoid. The worst-case error of a spherical model against
 * WGS-84 is about 0.3%, which at the ~40 km range this app cares about is a
 * hundred metres or so of horizontal distance and far below the angular
 * resolution of a phone's compass. Not worth the complexity of Vincenty.
 */
object Geodesy {
    /** IUGG mean Earth radius. The single radius used everywhere in this package. */
    const val EARTH_RADIUS_METERS: Double = 6_371_008.8

    private const val DEG_TO_RAD = Math.PI / 180.0
    private const val RAD_TO_DEG = 180.0 / Math.PI

    /**
     * Great-circle distance in metres, by the haversine formula:
     * a = sin²(Δφ/2) + cosφ1·cosφ2·sin²(Δλ/2); d = 2R·atan2(√a, √(1-a)).
     *
     * The atan2 form (rather than 2R·asin(√a)) stays well conditioned for
     * nearly antipodal points, where `a` approaches 1.
     */
    fun distanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val phi1 = lat1 * DEG_TO_RAD
        val phi2 = lat2 * DEG_TO_RAD
        val dPhi = phi2 - phi1
        val dLambda = (lon2 - lon1) * DEG_TO_RAD
        val sinHalfPhi = sin(dPhi / 2.0)
        val sinHalfLambda = sin(dLambda / 2.0)
        val a = (sinHalfPhi * sinHalfPhi + cos(phi1) * cos(phi2) * sinHalfLambda * sinHalfLambda)
            .coerceIn(0.0, 1.0)
        return 2.0 * EARTH_RADIUS_METERS * atan2(sqrt(a), sqrt(1.0 - a))
    }

    /**
     * Initial great-circle bearing from point 1 to point 2, in degrees from true
     * north, normalised to [0, 360).
     *
     * θ = atan2(sinΔλ·cosφ2, cosφ1·sinφ2 - sinφ1·cosφ2·cosΔλ).
     *
     * "Initial" because a great circle changes bearing as you walk it; over the
     * tens of kilometres this app deals with the change is negligible.
     *
     * Identical points have no defined bearing; 0 is returned by convention.
     */
    fun initialBearingDegrees(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double,
    ): Double {
        val phi1 = lat1 * DEG_TO_RAD
        val phi2 = lat2 * DEG_TO_RAD
        val dLambda = (lon2 - lon1) * DEG_TO_RAD
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        if (y == 0.0 && x == 0.0) return 0.0
        return normalizeDegrees(atan2(y, x) * RAD_TO_DEG)
    }

    /**
     * Dead reckoning: where something at (lat, lon) ends up after [seconds] of
     * travel along a constant track at a constant ground speed.
     *
     * Great-circle destination formula, with angular distance δ = d/R:
     * φ2 = asin(sinφ1·cosδ + cosφ1·sinδ·cosθ)
     * λ2 = λ1 + atan2(sinθ·sinδ·cosφ1, cosδ - sinφ1·sinφ2)
     *
     * A negative [groundSpeedMps] or [seconds] walks backwards along the track,
     * which is what a caller extrapolating into the past wants. Zero of either
     * returns the input point untouched.
     *
     * Latitude comes back clamped to [-90, 90] and longitude wrapped into
     * [-180, 180), so crossing the antimeridian is handled. A path that crosses
     * a pole is out of scope: the result stays finite but the longitude is not
     * meaningful.
     */
    fun advance(
        lat: Double,
        lon: Double,
        trackDegrees: Double,
        groundSpeedMps: Double,
        seconds: Double,
    ): LatLon {
        val distance = groundSpeedMps * seconds
        if (distance == 0.0) return LatLon(lat, normalizeLongitude(lon))

        val delta = distance / EARTH_RADIUS_METERS
        val theta = normalizeDegrees(trackDegrees) * DEG_TO_RAD
        val phi1 = lat * DEG_TO_RAD
        val lambda1 = lon * DEG_TO_RAD

        val sinPhi1 = sin(phi1)
        val cosPhi1 = cos(phi1)
        val sinDelta = sin(delta)
        val cosDelta = cos(delta)

        val sinPhi2 = (sinPhi1 * cosDelta + cosPhi1 * sinDelta * cos(theta)).coerceIn(-1.0, 1.0)
        val phi2 = asin(sinPhi2)
        val lambda2 = lambda1 + atan2(
            sin(theta) * sinDelta * cosPhi1,
            cosDelta - sinPhi1 * sinPhi2,
        )

        return LatLon(
            latitude = (phi2 * RAD_TO_DEG).coerceIn(-90.0, 90.0),
            longitude = normalizeLongitude(lambda2 * RAD_TO_DEG),
        )
    }

    /** Wrap any angle in degrees into [0, 360). */
    fun normalizeDegrees(degrees: Double): Double {
        val wrapped = degrees % 360.0
        return if (wrapped < 0.0) wrapped + 360.0 else wrapped
    }

    /** Wrap a longitude in degrees into [-180, 180). */
    fun normalizeLongitude(degrees: Double): Double = normalizeDegrees(degrees + 180.0) - 180.0
}
