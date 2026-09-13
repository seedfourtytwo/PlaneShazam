package systems.montara.flightpointer.device

import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.geo.Vec3
import systems.montara.flightpointer.model.OrientationAccuracy
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OrientationMathTest {
    // ---- accuracy mapping ----

    @Test
    fun `sensor accuracy statuses map onto the domain accuracies`() {
        assertEquals(
            OrientationAccuracy.HIGH,
            OrientationMath.orientationAccuracy(OrientationMath.SENSOR_STATUS_ACCURACY_HIGH),
        )
        assertEquals(
            OrientationAccuracy.MEDIUM,
            OrientationMath.orientationAccuracy(OrientationMath.SENSOR_STATUS_ACCURACY_MEDIUM),
        )
        assertEquals(
            OrientationAccuracy.LOW,
            OrientationMath.orientationAccuracy(OrientationMath.SENSOR_STATUS_ACCURACY_LOW),
        )
        assertEquals(
            OrientationAccuracy.UNRELIABLE,
            OrientationMath.orientationAccuracy(OrientationMath.SENSOR_STATUS_UNRELIABLE),
        )
    }

    @Test
    fun `no contact and unknown statuses are not treated as trustworthy`() {
        assertEquals(
            OrientationAccuracy.UNRELIABLE,
            OrientationMath.orientationAccuracy(OrientationMath.SENSOR_STATUS_NO_CONTACT),
        )
        assertEquals(OrientationAccuracy.UNRELIABLE, OrientationMath.orientationAccuracy(99))
    }

    @Test
    fun `the mirrored status constants still match the platform's values`() {
        // If these ever drift, the mapping above silently starts lying.
        assertEquals(-1, OrientationMath.SENSOR_STATUS_NO_CONTACT)
        assertEquals(0, OrientationMath.SENSOR_STATUS_UNRELIABLE)
        assertEquals(1, OrientationMath.SENSOR_STATUS_ACCURACY_LOW)
        assertEquals(2, OrientationMath.SENSOR_STATUS_ACCURACY_MEDIUM)
        assertEquals(3, OrientationMath.SENSOR_STATUS_ACCURACY_HIGH)
    }

    // ---- matrix direction ----

    @Test
    fun `the matrix maps device vectors into world coordinates, not the other way`() {
        // Phone held upright, camera pointed at the horizon due north, no
        // declination. The contract's matrix is device-to-world, so feeding it a
        // device axis must give that axis written in ENU.
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 0.0), 0.0)

        // Screen-right is world east.
        assertVecEquals(Vec3.EAST, deviceToWorld * DEVICE_X)
        // Screen-up is world up.
        assertVecEquals(Vec3.UP, deviceToWorld * DEVICE_Y)
        // Out of the screen face is *south* — the camera looks the other way.
        assertVecEquals(Vec3(0.0, -1.0, 0.0), deviceToWorld * DEVICE_Z)
        // Which is the whole point: -column(2) is where the rear camera looks.
        assertVecEquals(Vec3.NORTH, deviceToWorld.column(2) * -1.0)
    }

    @Test
    fun `the matrix is not the world-to-device transpose`() {
        // The regression this file exists for. An upright phone's matrix differs
        // from its own transpose, so passing the inverse by mistake is caught
        // here rather than on a rooftop.
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 0.0), 0.0)

        assertNotEquals(deviceToWorld, deviceToWorld.transpose())
        // For this pose the old transposed matrix was a full 180 degrees out: a
        // consumer reading -column(2) would have the camera looking due *south*
        // while the phone points due north. Bubbles for aircraft in front of the
        // user would have been culled as behind the lens, and vice versa.
        assertVecEquals(Vec3(0.0, -1.0, 0.0), deviceToWorld.transpose().column(2) * -1.0)
    }

    @Test
    fun `a phone facing east puts world east on the camera axis`() {
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 90.0), 0.0)

        assertVecEquals(Vec3.EAST, deviceToWorld.column(2) * -1.0)
        // Looking east, screen-right points south.
        assertVecEquals(Vec3(0.0, -1.0, 0.0), deviceToWorld * DEVICE_X)
    }

    @Test
    fun `a level sensor matrix is passed through untouched`() {
        // The identity is the one case where the direction is invisible — it is
        // its own transpose — so it is asserted only to pin the pass-through,
        // never as evidence about direction. Compared with a tolerance because a
        // zero declination produces a signed zero or two on the way through.
        assertMatEquals(Mat3.IDENTITY, OrientationMath.deviceToWorldMatrix(Mat3.IDENTITY, 0.0))
    }

    // ---- declination ----

    @Test
    fun `an easterly declination turns the camera azimuth clockwise by that much`() {
        // The phone points at magnetic north. GeomagneticField documents positive
        // declination as the magnetic field being rotated *east* of true north, so
        // magnetic north IS true azimuth 10 and that is where the camera must be
        // reported as pointing. A sign error here shows up as a 10 degree offset
        // that looks exactly like a miscalibrated compass.
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 0.0), 10.0)

        assertEquals(10.0, cameraAzimuthDegrees(deviceToWorld), 1e-9)
    }

    @Test
    fun `westerly declination turns the azimuth anticlockwise`() {
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 30.0), -7.5)

        assertEquals(22.5, cameraAzimuthDegrees(deviceToWorld), 1e-9)
    }

    @Test
    fun `zero declination changes nothing`() {
        val deviceToWorld = OrientationMath.deviceToWorldMatrix(uprightPhone(azimuthDegrees = 217.0), 0.0)

        assertEquals(217.0, cameraAzimuthDegrees(deviceToWorld), 1e-9)
    }

    @Test
    fun `the declination rotates the world and not the device, for a tilted phone`() {
        // The multiplication-order test. Declination must rotate the frame the
        // matrix maps *into*, so a tilted camera swings in azimuth and keeps its
        // elevation. Right-multiplying instead rotates about *device* z, which
        // leaves the camera axis entirely alone — so the azimuth assertion is what
        // catches the wrong side, and it only catches it because the phone is
        // tilted: for a level phone device z is world up and the orders agree.
        val sensorMatrix = tiltedPhone(azimuthDegrees = 40.0, elevationDegrees = 55.0)

        val deviceToWorld = OrientationMath.deviceToWorldMatrix(sensorMatrix, 12.0)

        assertEquals(52.0, cameraAzimuthDegrees(deviceToWorld), 1e-9)
        assertEquals(55.0, cameraElevationDegrees(deviceToWorld), 1e-9)
        // And the wrong order really is wrong, not merely a different spelling.
        val wrongSide = OrientationMath.multiply(sensorMatrix, OrientationMath.declinationRotation(12.0))
        assertEquals(40.0, cameraAzimuthDegrees(wrongSide), 1e-9)
        assertNotEquals(deviceToWorld, wrongSide)
    }

    @Test
    fun `declination leaves a tilted phone's roll and elevation alone`() {
        // Rotating the world about up must not change how far off level the phone
        // is, nor the angle between screen-up and the camera axis.
        val sensorMatrix = tiltedPhone(azimuthDegrees = 200.0, elevationDegrees = -25.0)

        val deviceToWorld = OrientationMath.deviceToWorldMatrix(sensorMatrix, -9.0)

        assertEquals(191.0, cameraAzimuthDegrees(deviceToWorld), 1e-9)
        assertEquals(-25.0, cameraElevationDegrees(deviceToWorld), 1e-9)
        // A yaw about world up cannot change how far screen-up leans from world
        // up, which is the roll the projection reads out of column 1.
        assertEquals(
            sensorMatrix.column(1) dot Vec3.UP,
            deviceToWorld.column(1) dot Vec3.UP,
            1e-12,
        )
        // Still a rotation: orthonormal, so the projection's ratios stay sane.
        assertOrthonormal(deviceToWorld)
    }

    @Test
    fun `the corrected matrix is still a rotation`() {
        assertOrthonormal(
            OrientationMath.deviceToWorldMatrix(tiltedPhone(133.0, 71.0), 17.25),
        )
    }

    @Test
    fun `the declination rotation adds the declination to a vector's azimuth`() {
        // Magnetic north, written in the magnetic frame, is (0, 1, 0).
        val rotated = OrientationMath.declinationRotation(12.0) * Vec3.NORTH

        assertEquals(12.0, azimuthDegrees(rotated), 1e-9)
        assertEquals(0.0, rotated.z, 1e-12)
    }

    @Test
    fun `the declination rotation leaves the up axis alone`() {
        assertVecEquals(Vec3.UP, OrientationMath.declinationRotation(17.0) * Vec3.UP)
    }

    @Test
    fun `the float overload reads the sensor's row-major layout`() {
        // Row-major device-to-world, so the columns are the device axes: device
        // +x is south, +y is east, +z is up — a phone lying face up with its top
        // edge pointing east.
        val rowMajor = floatArrayOf(
            0f, 1f, 0f,
            -1f, 0f, 0f,
            0f, 0f, 1f,
        )

        val deviceToWorld = OrientationMath.deviceToWorldMatrix(rowMajor, 0.0)

        // Read back as device-to-world: device +x is south, device +y is east.
        assertVecEquals(Vec3(0.0, -1.0, 0.0), deviceToWorld * DEVICE_X)
        assertVecEquals(Vec3.EAST, deviceToWorld * DEVICE_Y)
        // Face up means the rear camera looks straight down.
        assertVecEquals(Vec3(0.0, 0.0, -1.0), deviceToWorld.column(2) * -1.0)
        // A wrong row/column reading would transpose it, which this matrix detects.
        assertNotEquals(deviceToWorld, deviceToWorld.transpose())
    }

    // ---- matrix product ----

    @Test
    fun `multiply applies the right-hand matrix first`() {
        val quarterTurn = OrientationMath.declinationRotation(90.0)
        val eighthTurn = OrientationMath.declinationRotation(45.0)

        val combined = OrientationMath.multiply(quarterTurn, eighthTurn)

        assertEquals(135.0, azimuthDegrees(combined * Vec3.NORTH), 1e-9)
    }

    // ---- declination cache ----

    @Test
    fun `an empty cache is stale`() {
        assertTrue(OrientationMath.isDeclinationStale(null, 51.5, -0.1, DAY_ONE))
    }

    @Test
    fun `a cache built here today is fresh`() {
        val cached = cacheAt(51.5, -0.1, DAY_ONE)

        assertFalse(OrientationMath.isDeclinationStale(cached, 51.5, -0.1, DAY_ONE + 60_000L))
    }

    @Test
    fun `moving less than a kilometre keeps the cache`() {
        val cached = cacheAt(51.5, -0.1, DAY_ONE)
        // 0.005 degrees of latitude is about 556 m.
        assertFalse(OrientationMath.isDeclinationStale(cached, 51.505, -0.1, DAY_ONE))
    }

    @Test
    fun `moving more than a kilometre invalidates the cache`() {
        val cached = cacheAt(51.5, -0.1, DAY_ONE)
        // 0.02 degrees of latitude is about 2.2 km.
        assertTrue(OrientationMath.isDeclinationStale(cached, 51.52, -0.1, DAY_ONE))
    }

    @Test
    fun `crossing midnight invalidates the cache even when standing still`() {
        val cached = cacheAt(51.5, -0.1, DAY_ONE)

        assertTrue(OrientationMath.isDeclinationStale(cached, 51.5, -0.1, DAY_ONE + MILLIS_PER_DAY))
    }

    @Test
    fun `the day index rolls over at the epoch day boundary`() {
        assertEquals(0L, OrientationMath.dayIndex(0L))
        assertEquals(0L, OrientationMath.dayIndex(MILLIS_PER_DAY - 1L))
        assertEquals(1L, OrientationMath.dayIndex(MILLIS_PER_DAY))
        // Before the epoch, floor division must not round towards zero.
        assertEquals(-1L, OrientationMath.dayIndex(-1L))
    }

    // ---- screen rotation ----

    @Test
    fun `surface rotations map onto quarter turns`() {
        assertEquals(ScreenRotation.NATURAL, ScreenRotation.ofSurfaceRotation(0))
        assertEquals(ScreenRotation.QUARTER_TURN, ScreenRotation.ofSurfaceRotation(1))
        assertEquals(ScreenRotation.HALF_TURN, ScreenRotation.ofSurfaceRotation(2))
        assertEquals(ScreenRotation.THREE_QUARTER_TURN, ScreenRotation.ofSurfaceRotation(3))
        assertEquals(ScreenRotation.NATURAL, ScreenRotation.ofSurfaceRotation(7))
    }

    private companion object {
        const val MILLIS_PER_DAY = 86_400_000L

        /** An arbitrary instant well inside one epoch day. */
        const val DAY_ONE = 1_700_000_000_000L

        val DEG_TO_RAD = Math.PI / 180.0
        val RAD_TO_DEG = 180.0 / Math.PI

        fun cacheAt(
            latitude: Double,
            longitude: Double,
            timeMillis: Long,
        ) = CachedDeclination(
            latitude = latitude,
            longitude = longitude,
            dayIndex = OrientationMath.dayIndex(timeMillis),
            declinationDegrees = 1.0,
        )

        /** The device basis vectors, in device coordinates. */
        val DEVICE_X = Vec3(1.0, 0.0, 0.0)
        val DEVICE_Y = Vec3(0.0, 1.0, 0.0)
        val DEVICE_Z = Vec3(0.0, 0.0, 1.0)

        /**
         * A device-to-world matrix for a phone whose rear camera points at
         * [azimuthDegrees] / [elevationDegrees], held with no roll — screen
         * towards the user, screen-up as high as the tilt allows.
         *
         * Columns are the device axes in ENU: +x across the screen to the right,
         * +y up the screen, +z out of the screen towards the user. The camera
         * looks along -z, so column 2 is the *back* azimuth.
         */
        fun tiltedPhone(
            azimuthDegrees: Double,
            elevationDegrees: Double,
        ): Mat3 {
            val a = azimuthDegrees * DEG_TO_RAD
            val e = elevationDegrees * DEG_TO_RAD
            val right = Vec3(cos(a), -sin(a), 0.0)
            val forward = Vec3(sin(a) * cos(e), cos(a) * cos(e), sin(e))
            // right x forward, which makes (right, up, -forward) right-handed.
            val up = right cross forward
            return Mat3(
                right.x, up.x, -forward.x,
                right.y, up.y, -forward.y,
                right.z, up.z, -forward.z,
            )
        }

        /** The level case, which is all most of these tests need. */
        fun uprightPhone(azimuthDegrees: Double): Mat3 = tiltedPhone(azimuthDegrees, 0.0)

        /**
         * Where the rear camera points, read out of a device-to-world matrix the
         * way `SkyEngine` and `CameraProjection` read it: device -z is the camera
         * axis, so that is the negated third column.
         */
        fun cameraAxis(deviceToWorld: Mat3): Vec3 = deviceToWorld.column(2) * -1.0

        fun cameraAzimuthDegrees(deviceToWorld: Mat3): Double = azimuthDegrees(cameraAxis(deviceToWorld))

        fun cameraElevationDegrees(deviceToWorld: Mat3): Double {
            val axis = cameraAxis(deviceToWorld)
            return atan2(axis.z, hypot(axis.x, axis.y)) * RAD_TO_DEG
        }

        fun azimuthDegrees(enu: Vec3): Double {
            val degrees = atan2(enu.x, enu.y) * RAD_TO_DEG
            return if (degrees < 0.0) degrees + 360.0 else degrees
        }

        /** A rotation matrix has unit, mutually perpendicular columns. */
        fun assertOrthonormal(m: Mat3) {
            val columns = listOf(m.column(0), m.column(1), m.column(2))
            columns.forEachIndexed { i, c ->
                assertEquals(1.0, c.length(), 1e-12, "column $i is not a unit vector")
            }
            assertEquals(0.0, columns[0] dot columns[1], 1e-12, "columns 0 and 1 are not perpendicular")
            assertEquals(0.0, columns[1] dot columns[2], 1e-12, "columns 1 and 2 are not perpendicular")
            assertEquals(0.0, columns[0] dot columns[2], 1e-12, "columns 0 and 2 are not perpendicular")
        }

        fun assertMatEquals(
            expected: Mat3,
            actual: Mat3,
        ) {
            repeat(3) { i -> assertVecEquals(expected.column(i), actual.column(i)) }
        }

        fun assertVecEquals(
            expected: Vec3,
            actual: Vec3,
        ) {
            assertEquals(expected.x, actual.x, 1e-12, "x of $actual")
            assertEquals(expected.y, actual.y, 1e-12, "y of $actual")
            assertEquals(expected.z, actual.z, 1e-12, "z of $actual")
        }
    }
}
