package systems.montara.flightpointer.geo

import kotlin.math.hypot

/**
 * A minimal immutable 3D vector.
 *
 * Used throughout this package for ENU (East-North-Up) direction vectors, where
 * [x] points east, [y] points north and [z] points up. That is a right-handed
 * frame: east x north = up.
 */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scalar: Double): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)

    /** Dot product: |a||b|cos(angle). */
    infix fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z

    /** Cross product: a vector perpendicular to both, with magnitude |a||b|sin(angle). */
    infix fun cross(other: Vec3): Vec3 =
        Vec3(
            y * other.z - z * other.y,
            z * other.x - x * other.z,
            x * other.y - y * other.x,
        )

    /**
     * Euclidean length. Computed with nested [hypot] so that vectors with very
     * large or very small components do not overflow or underflow on squaring.
     */
    fun length(): Double = hypot(x, hypot(y, z))

    /**
     * A vector of length 1 in the same direction.
     *
     * The zero vector has no direction, so it is returned unchanged rather than
     * producing NaN; callers that care should check [length] first.
     */
    fun normalized(): Vec3 {
        val len = length()
        return if (len == 0.0) ZERO else Vec3(x / len, y / len, z / len)
    }

    companion object {
        val ZERO: Vec3 = Vec3(0.0, 0.0, 0.0)
        val EAST: Vec3 = Vec3(1.0, 0.0, 0.0)
        val NORTH: Vec3 = Vec3(0.0, 1.0, 0.0)
        val UP: Vec3 = Vec3(0.0, 0.0, 1.0)
    }
}
