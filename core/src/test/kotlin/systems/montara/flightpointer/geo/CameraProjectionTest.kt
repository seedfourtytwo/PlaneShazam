package systems.montara.flightpointer.geo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DEG = Math.PI / 180.0

/**
 * A device held so the rear camera looks due north and level, with no roll.
 *
 * Built from exact ones and zeros rather than from trigonometry, so the
 * frame-edge assertions below are exact rather than within an epsilon. Columns
 * are (device x = east, device y = up, device z = south), i.e. the camera axis
 * (device -z) is north.
 */
private val LOOKING_NORTH_LEVEL =
    Mat3.ofRowMajor(
        doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, 0.0, -1.0,
            0.0, 1.0, 0.0,
        ),
    )

/**
 * Test-only construction of the rotation matrix a phone's sensors would report
 * while the rear camera looks at ([azimuthDegrees], [elevationDegrees]) with the
 * given roll. Columns are the device axes expressed in ENU.
 */
private fun lookingAt(
    azimuthDegrees: Double,
    elevationDegrees: Double,
    rollDegrees: Double = 0.0,
): Mat3 {
    val forward = SkyGeometry.directionVector(azimuthDegrees, elevationDegrees)
    val levelRight = SkyGeometry.directionVector(azimuthDegrees + 90.0, 0.0)
    val cameraUp = levelRight cross forward
    val roll = rollDegrees * DEG
    val right = levelRight * cos(roll) + cameraUp * sin(roll)
    val up = cameraUp * cos(roll) - levelRight * sin(roll)
    val back = forward * -1.0
    return Mat3.ofRowMajor(
        doubleArrayOf(
            right.x, up.x, back.x,
            right.y, up.y, back.y,
            right.z, up.z, back.z,
        ),
    )
}

class CameraProjectionTest {
    private val squareFov = CameraProjection.FieldOfView(60.0, 60.0)
    private val wideFov = CameraProjection.FieldOfView(66.0, 50.0)

    @Test
    fun `field of view rejects nonsense`() {
        assertFailsWith<IllegalArgumentException> { CameraProjection.FieldOfView(0.0, 50.0) }
        assertFailsWith<IllegalArgumentException> { CameraProjection.FieldOfView(60.0, 180.0) }
        assertFailsWith<IllegalArgumentException> { CameraProjection.FieldOfView(-5.0, 50.0) }
    }

    @Test
    fun `the hand-built level matrix agrees with one built from angles`() {
        // Guards the exact-arithmetic matrix the frame-edge assertions below rely on.
        val fromAngles = lookingAt(0.0, 0.0, 0.0)
        for (index in 0..2) {
            val a = LOOKING_NORTH_LEVEL.column(index)
            val b = fromAngles.column(index)
            assertEquals(a.x, b.x, 1e-15, "column $index x")
            assertEquals(a.y, b.y, 1e-15, "column $index y")
            assertEquals(a.z, b.z, 1e-15, "column $index z")
        }
    }

    @Test
    fun `a target dead ahead lands in the centre of the frame`() {
        val p = assertNotNull(CameraProjection.project(Vec3.NORTH, LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(0.5, p.x, 1e-15)
        assertEquals(0.5, p.y, 1e-15)
        assertTrue(p.inFrame)
    }

    @Test
    fun `a target dead ahead lands in the centre whatever way the phone is held`() {
        for (az in 0 until 360 step 37) {
            for (el in -60..80 step 35) {
                for (roll in 0 until 360 step 47) {
                    val rotation = lookingAt(az.toDouble(), el.toDouble(), roll.toDouble())
                    val target = SkyGeometry.directionVector(az.toDouble(), el.toDouble())
                    val p = assertNotNull(CameraProjection.project(target, rotation, wideFov))
                    assertEquals(0.5, p.x, 1e-12, "x at az=$az el=$el roll=$roll")
                    assertEquals(0.5, p.y, 1e-12, "y at az=$az el=$el roll=$roll")
                }
            }
        }
    }

    @Test
    fun `a target behind the camera returns null`() {
        assertNull(CameraProjection.project(Vec3(0.0, -1.0, 0.0), LOOKING_NORTH_LEVEL, wideFov))
        assertNull(CameraProjection.project(Vec3(0.3, -0.1, 0.2), LOOKING_NORTH_LEVEL, wideFov))
    }

    @Test
    fun `a target exactly ninety degrees off the camera axis returns null`() {
        // Right on the plane of the lens: the gnomonic projection sends it to infinity.
        assertNull(CameraProjection.project(Vec3.EAST, LOOKING_NORTH_LEVEL, wideFov))
        assertNull(CameraProjection.project(Vec3.UP, LOOKING_NORTH_LEVEL, wideFov))
    }

    @Test
    fun `the zero vector has no direction and returns null`() {
        assertNull(CameraProjection.project(Vec3.ZERO, LOOKING_NORTH_LEVEL, wideFov))
    }

    @Test
    fun `a target at exactly half the horizontal field of view lands on the frame edge`() {
        val halfFov = tan(wideFov.horizontalDegrees / 2.0 * DEG)
        val right = assertNotNull(CameraProjection.project(Vec3(halfFov, 1.0, 0.0), LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(1.0, right.x, 0.0)
        assertEquals(0.5, right.y, 1e-15)
        assertTrue(right.inFrame, "the exact edge counts as inside the frame")

        val left = assertNotNull(CameraProjection.project(Vec3(-halfFov, 1.0, 0.0), LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(0.0, left.x, 0.0)
        assertTrue(left.inFrame)
    }

    @Test
    fun `a target at exactly half the vertical field of view lands on the top and bottom edges`() {
        val halfFov = tan(wideFov.verticalDegrees / 2.0 * DEG)
        val top = assertNotNull(CameraProjection.project(Vec3(0.0, 1.0, halfFov), LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(0.0, top.y, 0.0, "up is towards y = 0")
        assertEquals(0.5, top.x, 1e-15)
        assertTrue(top.inFrame)

        val bottom = assertNotNull(CameraProjection.project(Vec3(0.0, 1.0, -halfFov), LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(1.0, bottom.y, 0.0)
        assertTrue(bottom.inFrame)
    }

    @Test
    fun `a target just outside the field of view is reported outside the frame`() {
        val beyond = tan(wideFov.horizontalDegrees / 2.0 * DEG) * 1.0001
        val p = assertNotNull(CameraProjection.project(Vec3(beyond, 1.0, 0.0), LOOKING_NORTH_LEVEL, wideFov))
        assertTrue(p.x > 1.0)
        assertFalse(p.inFrame)
    }

    @Test
    fun `the projection is perspective not linear in angle`() {
        // A quarter of the FOV off-axis. A linear angle-to-pixel map would put this
        // at x = 0.75; the correct gnomonic map puts it at tan(15) / tan(30) of the way.
        val quarter = tan(15.0 * DEG)
        val p = assertNotNull(CameraProjection.project(Vec3(quarter, 1.0, 0.0), LOOKING_NORTH_LEVEL, squareFov))
        val expected = 0.5 + 0.5 * tan(15.0 * DEG) / tan(30.0 * DEG)
        assertEquals(0.7320508075688772, expected, 1e-15)
        assertEquals(expected, p.x, 1e-15)
        assertTrue(abs(p.x - 0.75) > 0.015, "linear mapping would have given 0.75, got ${p.x}")
    }

    @Test
    fun `a narrower field of view pushes the same target further out`() {
        val target = Vec3(tan(10.0 * DEG), 1.0, 0.0)
        val wide =
            assertNotNull(
                CameraProjection.project(target, LOOKING_NORTH_LEVEL, CameraProjection.FieldOfView(80.0, 60.0)),
            )
        val narrow =
            assertNotNull(
                CameraProjection.project(target, LOOKING_NORTH_LEVEL, CameraProjection.FieldOfView(40.0, 30.0)),
            )
        assertTrue(narrow.x > wide.x)
    }

    @Test
    fun `a target to the right of the camera axis lands on the right of the frame`() {
        val p = assertNotNull(CameraProjection.project(SkyGeometry.directionVector(10.0, 0.0), lookingAt(0.0, 0.0), wideFov))
        assertTrue(p.x > 0.5, "azimuth clockwise of the camera axis is to the right")
        assertEquals(0.5, p.y, 1e-12)
    }

    @Test
    fun `a target above the camera axis lands above the centre of the frame`() {
        val p = assertNotNull(CameraProjection.project(SkyGeometry.directionVector(0.0, 10.0), lookingAt(0.0, 0.0), wideFov))
        assertTrue(p.y < 0.5, "higher in the sky means smaller y")
        assertEquals(0.5, p.x, 1e-12)
    }

    @Test
    fun `rolling the phone ninety degrees turns a sideways offset into a vertical one`() {
        val target = SkyGeometry.directionVector(10.0, 0.0)
        val upright = assertNotNull(CameraProjection.project(target, lookingAt(0.0, 0.0, 0.0), squareFov))
        val rolled = assertNotNull(CameraProjection.project(target, lookingAt(0.0, 0.0, 90.0), squareFov))
        assertEquals(0.5, rolled.x, 1e-12)
        assertTrue(rolled.y > 0.5, "expected the target to swing below centre, got ${rolled.y}")
        // Same angular offset, so the same distance from the centre, just turned by 90 degrees.
        assertEquals(upright.x - 0.5, rolled.y - 0.5, 1e-12)
    }

    @Test
    fun `rolling the phone a full turn changes nothing`() {
        val target = SkyGeometry.directionVector(10.0, 5.0)
        val a = assertNotNull(CameraProjection.project(target, lookingAt(20.0, 30.0, 0.0), wideFov))
        val b = assertNotNull(CameraProjection.project(target, lookingAt(20.0, 30.0, 360.0), wideFov))
        assertEquals(a.x, b.x, 1e-12)
        assertEquals(a.y, b.y, 1e-12)
    }

    @Test
    fun `the target magnitude does not affect the screen position`() {
        val near = Vec3(0.3, 1.0, 0.1)
        val far = near * 40_000.0
        val a = assertNotNull(CameraProjection.project(near, LOOKING_NORTH_LEVEL, wideFov))
        val b = assertNotNull(CameraProjection.project(far, LOOKING_NORTH_LEVEL, wideFov))
        assertEquals(a.x, b.x, 1e-12)
        assertEquals(a.y, b.y, 1e-12)
    }

    // --- heading across the screen ------------------------------------------

    private val ahead = Vec3(0.0, 10_000.0, 0.0)

    @Test
    fun `flying east across a camera looking north heads right`() {
        val heading = CameraProjection.screenHeadingDegrees(ahead, Vec3.EAST, LOOKING_NORTH_LEVEL, wideFov)
        assertEquals(90.0, assertNotNull(heading), 1e-6)
    }

    @Test
    fun `flying west heads left and climbing heads up`() {
        val west = CameraProjection.screenHeadingDegrees(ahead, Vec3.EAST * -1.0, LOOKING_NORTH_LEVEL, wideFov)
        assertEquals(270.0, assertNotNull(west), 1e-6)
        val up = CameraProjection.screenHeadingDegrees(ahead, Vec3.UP, LOOKING_NORTH_LEVEL, wideFov)
        assertEquals(0.0, assertNotNull(up), 1e-6)
    }

    @Test
    fun `a diagonal stays diagonal on a non-square preview`() {
        // North-east and up in equal measure: 45 degrees on a real, square-pixel
        // screen, whatever the preview's aspect ratio does to normalised units.
        val heading = CameraProjection.screenHeadingDegrees(ahead, Vec3(1.0, 0.0, 1.0), LOOKING_NORTH_LEVEL, wideFov)
        assertEquals(45.0, assertNotNull(heading), 1e-3)
    }

    @Test
    fun `rolling the phone turns the heading with it`() {
        val rolled = lookingAt(azimuthDegrees = 0.0, elevationDegrees = 0.0, rollDegrees = 30.0)
        val heading = assertNotNull(CameraProjection.screenHeadingDegrees(ahead, Vec3.EAST, rolled, wideFov))
        // The image turns against the roll, so "right" is no longer exactly 90.
        assertTrue(abs(heading - 90.0) > 20.0, "got $heading")
        assertTrue(abs(abs(heading - 90.0) - 30.0) < 1e-3, "got $heading")
    }

    @Test
    fun `flying straight at the camera has no honest on-screen heading`() {
        assertNull(CameraProjection.screenHeadingDegrees(ahead, Vec3.NORTH * -1.0, LOOKING_NORTH_LEVEL, wideFov))
        assertNull(CameraProjection.screenHeadingDegrees(ahead, Vec3.NORTH, LOOKING_NORTH_LEVEL, wideFov))
    }

    @Test
    fun `no motion and a target behind the lens give no heading`() {
        assertNull(CameraProjection.screenHeadingDegrees(ahead, Vec3.ZERO, LOOKING_NORTH_LEVEL, wideFov))
        assertNull(CameraProjection.screenHeadingDegrees(ahead * -1.0, Vec3.EAST, LOOKING_NORTH_LEVEL, wideFov))
    }
}
