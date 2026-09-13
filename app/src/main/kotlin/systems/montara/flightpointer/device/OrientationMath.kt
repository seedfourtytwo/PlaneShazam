package systems.montara.flightpointer.device

import systems.montara.flightpointer.geo.Geodesy
import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.model.OrientationAccuracy
import kotlin.math.cos
import kotlin.math.sin

/**
 * The arithmetic behind [AndroidOrientationProvider], with no Android types in
 * sight.
 *
 * It lives apart from the plumbing for one reason: every mistake this file can
 * make — a matrix handed out in the wrong direction, a declination applied with
 * the wrong sign or on the wrong side of the product, an accuracy silently
 * flattened to UNRELIABLE — shows up on a phone as "the bubbles are in the wrong
 * place", which is indistinguishable from a bug in the projection. Pure
 * functions over plain numbers can be pinned down by tests on the JVM instead.
 */
object OrientationMath {
    private const val DEG_TO_RAD = Math.PI / 180.0

    /**
     * Mirrors of `SensorManager.SENSOR_STATUS_*`.
     *
     * Copied rather than imported so that this file — and therefore its tests —
     * needs no `android.*` classes and no Robolectric. The values are frozen
     * public platform API, so the duplication cannot drift.
     */
    const val SENSOR_STATUS_NO_CONTACT: Int = -1
    const val SENSOR_STATUS_UNRELIABLE: Int = 0
    const val SENSOR_STATUS_ACCURACY_LOW: Int = 1
    const val SENSOR_STATUS_ACCURACY_MEDIUM: Int = 2
    const val SENSOR_STATUS_ACCURACY_HIGH: Int = 3

    /** Refresh the declination once the observer has moved this far. */
    const val DECLINATION_REFRESH_DISTANCE_METERS: Double = 1_000.0

    private const val MILLIS_PER_DAY: Long = 24L * 60L * 60L * 1_000L

    /**
     * How the platform's accuracy hint maps onto the domain's.
     *
     * This is the value that decides whether the user is told to wave the phone
     * in a figure of eight, so an unknown status becomes UNRELIABLE rather than
     * something optimistic. `SENSOR_STATUS_NO_CONTACT` is not a rotation-vector
     * status in practice, but it means "this reading is worthless" wherever it
     * does appear, which is UNRELIABLE too.
     */
    fun orientationAccuracy(sensorStatus: Int): OrientationAccuracy =
        when (sensorStatus) {
            SENSOR_STATUS_ACCURACY_HIGH -> OrientationAccuracy.HIGH
            SENSOR_STATUS_ACCURACY_MEDIUM -> OrientationAccuracy.MEDIUM
            SENSOR_STATUS_ACCURACY_LOW -> OrientationAccuracy.LOW
            SENSOR_STATUS_UNRELIABLE -> OrientationAccuracy.UNRELIABLE
            SENSOR_STATUS_NO_CONTACT -> OrientationAccuracy.UNRELIABLE
            else -> OrientationAccuracy.UNRELIABLE
        }

    /**
     * The rotation that turns coordinates in the *magnetic* ENU frame into
     * coordinates in the *true* ENU frame.
     *
     * Declination is the angle from true north to magnetic north, positive east —
     * `GeomagneticField.getDeclination()` is documented as "positive means the
     * magnetic field is rotated east that much from true north", so magnetic
     * north is *clockwise* of true north for a positive D, and a direction that
     * reads as magnetic azimuth A is at true azimuth `A + D`. (The aviation
     * mnemonic is the same rule: "east is least" going the other way, true to
     * magnetic.)
     *
     * So magnetic north, written in the true frame, is the horizontal unit vector
     * at azimuth D: `(sin D, cos D, 0)`. Building the matrix from the magnetic
     * basis vectors expressed in the true frame — magnetic east at azimuth D+90,
     * magnetic north at azimuth D, up unchanged — gives, as columns:
     *
     * ```
     * [ cos D   sin D   0 ]
     * [ -sin D  cos D   0 ]
     * [ 0       0       1 ]
     * ```
     *
     * which is a rotation about the up axis. Multiplying a magnetic-frame vector
     * by it adds D to the vector's azimuth, which is exactly the correction the
     * geometry wants: the compass says "north" and means a direction D degrees
     * away from the north the aircraft positions are referenced to.
     */
    fun declinationRotation(declinationDegrees: Double): Mat3 {
        val d = declinationDegrees * DEG_TO_RAD
        val cosD = cos(d)
        val sinD = sin(d)
        return Mat3(
            cosD, sinD, 0.0,
            -sinD, cosD, 0.0,
            0.0, 0.0, 1.0,
        )
    }

    /**
     * The orientation matrix the engine contract asks for: one that rotates a
     * **device**-space vector into world ENU coordinates referenced to **true**
     * north.
     *
     * This is the same direction `SensorManager.getRotationMatrixFromVector`
     * already produces, so the matrix is passed through rather than inverted. Its
     * columns are the device axes written in ENU — column 0 screen-right, column
     * 1 screen-up, column 2 out of the screen face — and both consumers read it
     * that way: `CameraProjection.project` pulls the axes out of the columns, and
     * `SkyEngine` takes `column(2) * -1.0` as the direction the rear camera looks.
     * Handing out the transpose instead type-checks and runs, and puts every
     * bubble in the wrong place while looking like a compass fault.
     *
     * The one correction is [declinationRotation], to re-reference the world
     * frame from magnetic to true north. It must be a **left** multiplication:
     * `C * R` applies R first (device to magnetic world) and then C (magnetic
     * world to true world), which rotates the frame the matrix maps *into*.
     * Right-multiplying would rotate the device's own axes about device z
     * instead — it leaves the camera axis untouched and merely rolls the image,
     * and because `C` is a rotation about *world* up the two orders agree only
     * when device z is world up, i.e. when the phone is lying flat.
     */
    fun deviceToWorldMatrix(
        deviceToMagneticWorldRowMajor: FloatArray,
        declinationDegrees: Double,
    ): Mat3 {
        require(deviceToMagneticWorldRowMajor.size >= 9) {
            "a 3x3 rotation matrix needs 9 values, got ${deviceToMagneticWorldRowMajor.size}"
        }
        val deviceToMagneticWorld = Mat3.ofRowMajor(
            DoubleArray(9) { deviceToMagneticWorldRowMajor[it].toDouble() },
        )
        return deviceToWorldMatrix(deviceToMagneticWorld, declinationDegrees)
    }

    /** [deviceToWorldMatrix] for a matrix that is already a [Mat3]. */
    fun deviceToWorldMatrix(
        deviceToMagneticWorld: Mat3,
        declinationDegrees: Double,
    ): Mat3 = multiply(declinationRotation(declinationDegrees), deviceToMagneticWorld)

    /**
     * Matrix product, row-major. [Mat3] deliberately carries only what the geo
     * package needs, which does not include this, and core is not ours to change.
     */
    fun multiply(
        a: Mat3,
        b: Mat3,
    ): Mat3 =
        Mat3(
            a.m00 * b.m00 + a.m01 * b.m10 + a.m02 * b.m20,
            a.m00 * b.m01 + a.m01 * b.m11 + a.m02 * b.m21,
            a.m00 * b.m02 + a.m01 * b.m12 + a.m02 * b.m22,
            a.m10 * b.m00 + a.m11 * b.m10 + a.m12 * b.m20,
            a.m10 * b.m01 + a.m11 * b.m11 + a.m12 * b.m21,
            a.m10 * b.m02 + a.m11 * b.m12 + a.m12 * b.m22,
            a.m20 * b.m00 + a.m21 * b.m10 + a.m22 * b.m20,
            a.m20 * b.m01 + a.m21 * b.m11 + a.m22 * b.m21,
            a.m20 * b.m02 + a.m21 * b.m12 + a.m22 * b.m22,
        )

    /** Whole days since the epoch, used only to notice that the date rolled over. */
    fun dayIndex(timeMillis: Long): Long = Math.floorDiv(timeMillis, MILLIS_PER_DAY)

    /**
     * Whether the cached magnetic declination has to be computed again.
     *
     * Declination changes over kilometres and over months, never between sensor
     * events, so building a `GeomagneticField` at the 50 Hz the rotation vector
     * arrives at would be pure waste. A kilometre of movement is worth a few
     * thousandths of a degree of declination in most of the world — well under
     * the phone's compass error — so the threshold is about keeping the cache
     * from going stale over a long drive rather than about precision. The day
     * check catches the model's secular drift and costs nothing.
     */
    fun isDeclinationStale(
        cached: CachedDeclination?,
        latitude: Double,
        longitude: Double,
        timeMillis: Long,
    ): Boolean {
        if (cached == null) return true
        if (cached.dayIndex != dayIndex(timeMillis)) return true
        val moved = Geodesy.distanceMeters(cached.latitude, cached.longitude, latitude, longitude)
        return moved > DECLINATION_REFRESH_DISTANCE_METERS
    }
}

/** A magnetic declination and the place and day it was computed for. */
data class CachedDeclination(
    val latitude: Double,
    val longitude: Double,
    val dayIndex: Long,
    val declinationDegrees: Double,
)

/**
 * How far the displayed content is rotated from the device's *natural*
 * orientation, which is what `Surface.ROTATION_*` reports.
 *
 * Kept as an enum, free of Android constants, so the mapping onto
 * `SensorManager.remapCoordinateSystem`'s axis arguments is the only part that
 * needs a device.
 */
enum class ScreenRotation {
    NATURAL,
    QUARTER_TURN,
    HALF_TURN,
    THREE_QUARTER_TURN,
    ;

    companion object {
        /**
         * [surfaceRotation] is `Surface.ROTATION_0` through `ROTATION_270`, which
         * are the integers 0 to 3. Anything else — there is nothing else today —
         * is treated as natural, because leaving the matrix alone is the only
         * non-arbitrary fallback.
         */
        fun ofSurfaceRotation(surfaceRotation: Int): ScreenRotation =
            when (surfaceRotation) {
                1 -> QUARTER_TURN
                2 -> HALF_TURN
                3 -> THREE_QUARTER_TURN
                else -> NATURAL
            }
    }
}
