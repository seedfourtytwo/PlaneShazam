package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Traffic
import kotlin.math.abs
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Observer on the equator at sea level, so cardinal bearings come out exact. */
internal fun observerAt(
    latitude: Double = 0.0,
    longitude: Double = 0.0,
    altitudeMeters: Double = 0.0,
    azimuthDegrees: Double = 0.0,
    elevationDegrees: Double = 45.0,
): Observer =
    Observer(
        latitude = latitude,
        longitude = longitude,
        altitudeMeters = altitudeMeters,
        azimuthDegrees = azimuthDegrees,
        elevationDegrees = elevationDegrees,
        accuracy = OrientationAccuracy.HIGH,
    )

/** A fix placed [distanceMeters] from (0,0) on the given bearing, at [altitudeMeters]. */
internal fun fixAt(
    bearingDegrees: Double,
    distanceMeters: Double,
    altitudeMeters: Double,
    trackDegrees: Double = 90.0,
    groundSpeedMps: Double = 250.0,
    ageSeconds: Double = 0.0,
    fromLatitude: Double = 0.0,
    fromLongitude: Double = 0.0,
): Fix {
    val p = Geodesy.advance(fromLatitude, fromLongitude, bearingDegrees, distanceMeters, 1.0)
    return Fix(
        latitude = p.latitude,
        longitude = p.longitude,
        altitudeMeters = altitudeMeters,
        groundSpeedMps = groundSpeedMps,
        trackDegrees = trackDegrees,
        ageSeconds = ageSeconds,
    )
}

internal fun trafficOf(
    fix: Fix,
    hex: String = "400001",
    typeCode: String? = null,
): Traffic = Traffic(aircraft = Aircraft(hex = IcaoHex(hex), typeCode = typeCode), callsign = null, fix = fix)

class SkyGeometryTest {
    private val observer = observerAt()

    @Test
    fun `a plane directly overhead is at elevation 90 with a finite azimuth`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(0.0, 0.0, 10_000.0))
        assertEquals(90.0, sky.elevationDegrees, 1e-9)
        assertTrue(sky.azimuthDegrees.isFinite(), "azimuth must not be NaN when overhead")
        assertEquals(0.0, sky.azimuthDegrees, 1e-9)
        assertEquals(10_000.0, sky.slantRangeMeters, 1e-6)
    }

    @Test
    fun `overhead is measured from the observer altitude not from sea level`() {
        val high = observerAt(altitudeMeters = 2_000.0)
        val sky = SkyGeometry.skyPosition(high, fixAt(0.0, 0.0, 10_000.0))
        assertEquals(8_000.0, sky.slantRangeMeters, 1e-6)
        assertEquals(90.0, sky.elevationDegrees, 1e-9)
    }

    @Test
    fun `a plane below the observer is at elevation minus 90 when directly underneath`() {
        val high = observerAt(altitudeMeters = 12_000.0)
        val sky = SkyGeometry.skyPosition(high, fixAt(0.0, 0.0, 3_000.0))
        assertEquals(-90.0, sky.elevationDegrees, 1e-9)
        assertEquals(9_000.0, sky.slantRangeMeters, 1e-6)
    }

    @Test
    fun `a plane due north has azimuth 0`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(0.0, 20_000.0, 10_000.0))
        assertEquals(0.0, sky.azimuthDegrees, 1e-6)
    }

    @Test
    fun `a plane due west has azimuth 270`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(270.0, 20_000.0, 10_000.0))
        assertEquals(270.0, sky.azimuthDegrees, 1e-6)
    }

    @Test
    fun `a plane due east has azimuth 90 and due south 180`() {
        assertEquals(90.0, SkyGeometry.skyPosition(observer, fixAt(90.0, 20_000.0, 10_000.0)).azimuthDegrees, 1e-6)
        assertEquals(180.0, SkyGeometry.skyPosition(observer, fixAt(180.0, 20_000.0, 10_000.0)).azimuthDegrees, 1e-6)
    }

    @Test
    fun `azimuth is always in zero to 360`() {
        for (bearing in 0 until 360 step 7) {
            val az = SkyGeometry.skyPosition(observer, fixAt(bearing.toDouble(), 15_000.0, 9_000.0)).azimuthDegrees
            assertTrue(az >= 0.0 && az < 360.0, "azimuth $az from bearing $bearing out of range")
        }
    }

    @Test
    fun `slant range is the 3D distance not the ground distance`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(0.0, 10_000.0, 10_000.0))
        // Right triangle of two 10 km legs: the hypotenuse is ~14.14 km.
        assertEquals(14_142.0, sky.slantRangeMeters, 20.0)
        assertTrue(sky.slantRangeMeters > 10_000.0)
    }

    @Test
    fun `a plane at 200 km and 10 km altitude sits near the horizon not at 3 degrees`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(0.0, 200_000.0, 10_000.0))
        val flatEarth = atan(10_000.0 / 200_000.0) * 180.0 / Math.PI
        assertEquals(2.862, flatEarth, 0.001)
        // Earth curvature drops the target by ~d^2/(2R) = ~3.1 km at 200 km.
        assertEquals(1.96, sky.elevationDegrees, 0.05)
        assertTrue(sky.elevationDegrees < flatEarth - 0.5, "curvature correction was not applied")
    }

    @Test
    fun `a plane at the observer altitude 100 km away is below the horizon`() {
        val sky = SkyGeometry.skyPosition(observer, fixAt(0.0, 100_000.0, 0.0))
        assertTrue(sky.elevationDegrees < 0.0, "expected below horizon, got ${sky.elevationDegrees}")
        assertEquals(-0.45, sky.elevationDegrees, 0.02)
    }

    @Test
    fun `elevation falls monotonically as a plane at fixed altitude moves away`() {
        var previous = 91.0
        for (km in 0..250 step 10) {
            val el = SkyGeometry.skyPosition(observer, fixAt(0.0, km * 1_000.0, 10_000.0)).elevationDegrees
            assertTrue(el < previous, "elevation did not decrease at ${km}km: $el vs $previous")
            previous = el
        }
    }

    @Test
    fun `direction vector for due north is the north axis`() {
        assertVecEquals(Vec3.NORTH, SkyGeometry.directionVector(0.0, 0.0))
    }

    @Test
    fun `direction vector for due east is the east axis and west is its negative`() {
        assertVecEquals(Vec3.EAST, SkyGeometry.directionVector(90.0, 0.0))
        assertVecEquals(Vec3(-1.0, 0.0, 0.0), SkyGeometry.directionVector(270.0, 0.0))
    }

    @Test
    fun `direction vector straight up is the up axis whatever the azimuth`() {
        assertVecEquals(Vec3.UP, SkyGeometry.directionVector(0.0, 90.0))
        assertVecEquals(Vec3.UP, SkyGeometry.directionVector(137.0, 90.0))
    }

    @Test
    fun `direction vector below the horizon has a negative up component`() {
        val v = SkyGeometry.directionVector(0.0, -30.0)
        assertTrue(v.z < 0.0)
        assertEquals(-0.5, v.z, 1e-12)
    }

    @Test
    fun `direction vectors are always unit length`() {
        for (az in 0 until 360 step 13) {
            for (el in -90..90 step 11) {
                val v = SkyGeometry.directionVector(az.toDouble(), el.toDouble())
                assertEquals(1.0, v.length(), 1e-12, "not unit at az=$az el=$el")
            }
        }
    }

    @Test
    fun `direction vector normalises azimuths outside zero to 360`() {
        assertVecEquals(SkyGeometry.directionVector(45.0, 10.0), SkyGeometry.directionVector(405.0, 10.0))
        assertVecEquals(SkyGeometry.directionVector(350.0, 10.0), SkyGeometry.directionVector(-10.0, 10.0))
    }

    @Test
    fun `angular separation of a vector with itself is zero`() {
        val v = SkyGeometry.directionVector(37.0, 21.0)
        assertEquals(0.0, SkyGeometry.angularSeparationDegrees(v, v), 1e-12)
    }

    @Test
    fun `angular separation of perpendicular axes is 90`() {
        assertEquals(90.0, SkyGeometry.angularSeparationDegrees(Vec3.EAST, Vec3.NORTH), 1e-12)
        assertEquals(90.0, SkyGeometry.angularSeparationDegrees(Vec3.NORTH, Vec3.UP), 1e-12)
    }

    @Test
    fun `angular separation of opposite axes is 180`() {
        assertEquals(180.0, SkyGeometry.angularSeparationDegrees(Vec3.UP, Vec3(0.0, 0.0, -1.0)), 1e-12)
    }

    @Test
    fun `angular separation is accurate for vectors a ten-thousandth of a degree apart`() {
        val a = SkyGeometry.directionVector(0.0, 0.0)
        val b = SkyGeometry.directionVector(0.0001, 0.0)
        assertEquals(0.0001, SkyGeometry.angularSeparationDegrees(a, b), 1e-12)
    }

    @Test
    fun `angular separation is accurate for vectors nearly opposite`() {
        val a = SkyGeometry.directionVector(0.0, 0.0)
        val b = SkyGeometry.directionVector(179.9999, 0.0)
        // A naive acos(dot) loses ~1e-6 of a degree here; atan2 of the cross product does not.
        assertEquals(179.9999, SkyGeometry.angularSeparationDegrees(a, b), 1e-10)
    }

    @Test
    fun `angular separation is symmetric`() {
        val a = SkyGeometry.directionVector(12.0, 34.0)
        val b = SkyGeometry.directionVector(200.0, -5.0)
        assertEquals(
            SkyGeometry.angularSeparationDegrees(a, b),
            SkyGeometry.angularSeparationDegrees(b, a),
            1e-12,
        )
    }

    @Test
    fun `angular separation ignores vector magnitude`() {
        val a = Vec3.NORTH * 1_000.0
        val b = Vec3.EAST * 0.001
        assertEquals(90.0, SkyGeometry.angularSeparationDegrees(a, b), 1e-12)
    }

    @Test
    fun `angular separation with a zero vector is zero rather than NaN`() {
        val s = SkyGeometry.angularSeparationDegrees(Vec3.ZERO, Vec3.NORTH)
        assertTrue(s.isFinite(), "expected a finite value, got $s")
    }

    @Test
    fun `project dead-reckons the fix forward so the azimuth moves measurably`() {
        // 30 km due north, flying east at 250 m/s: 20 s carries it 5 km east.
        val traffic = trafficOf(fixAt(0.0, 30_000.0, 10_000.0, trackDegrees = 90.0, groundSpeedMps = 250.0))
        val now = SkyGeometry.project(traffic, observer, secondsSinceFix = 0.0)
        val later = SkyGeometry.project(traffic, observer, secondsSinceFix = 20.0)
        assertEquals(0.0, now.azimuthDegrees, 1e-6)
        assertEquals(9.46, later.azimuthDegrees, 0.1)
        assertTrue(abs(later.azimuthDegrees - now.azimuthDegrees) > 5.0)
    }

    @Test
    fun `project adds the fix age to the elapsed time`() {
        val fresh = trafficOf(fixAt(0.0, 30_000.0, 10_000.0, groundSpeedMps = 250.0, ageSeconds = 0.0))
        val stale = trafficOf(fixAt(0.0, 30_000.0, 10_000.0, groundSpeedMps = 250.0, ageSeconds = 20.0))
        val a = SkyGeometry.project(fresh, observer, secondsSinceFix = 20.0)
        val b = SkyGeometry.project(stale, observer, secondsSinceFix = 0.0)
        assertEquals(a.azimuthDegrees, b.azimuthDegrees, 1e-9)
        assertEquals(a.slantRangeMeters, b.slantRangeMeters, 1e-6)
    }

    @Test
    fun `project leaves an aircraft with no track where it reported`() {
        // No direction to carry it in, so carrying it anywhere — due north, say —
        // would be inventing a position.
        val fix = fixAt(0.0, 30_000.0, 10_000.0, groundSpeedMps = 250.0).copy(trackDegrees = null)
        val direct = SkyGeometry.skyPosition(observer, fix)
        val projected = SkyGeometry.project(trafficOf(fix), observer, secondsSinceFix = 15.0)
        assertEquals(direct.azimuthDegrees, projected.azimuthDegrees, 1e-12)
        assertEquals(direct.slantRangeMeters, projected.slantRangeMeters, 1e-9)
    }

    @Test
    fun `project with a stationary aircraft equals the raw sky position`() {
        val fix = fixAt(0.0, 30_000.0, 10_000.0, groundSpeedMps = 0.0, ageSeconds = 30.0)
        val direct = SkyGeometry.skyPosition(observer, fix)
        val projected = SkyGeometry.project(trafficOf(fix), observer, secondsSinceFix = 99.0)
        assertEquals(direct.azimuthDegrees, projected.azimuthDegrees, 1e-12)
        assertEquals(direct.elevationDegrees, projected.elevationDegrees, 1e-12)
        assertEquals(direct.slantRangeMeters, projected.slantRangeMeters, 1e-9)
    }

    @Test
    fun `project keeps the altitude of the fix`() {
        val traffic = trafficOf(fixAt(0.0, 5_000.0, 10_000.0, groundSpeedMps = 250.0))
        val projected = SkyGeometry.project(traffic, observer, secondsSinceFix = 10.0)
        assertTrue(projected.slantRangeMeters > 10_000.0)
        assertTrue(projected.elevationDegrees > 50.0)
    }

    private fun assertVecEquals(
        expected: Vec3,
        actual: Vec3,
        tolerance: Double = 1e-12,
    ) {
        assertEquals(expected.x, actual.x, tolerance, "x of $actual")
        assertEquals(expected.y, actual.y, tolerance, "y of $actual")
        assertEquals(expected.z, actual.z, tolerance, "z of $actual")
    }
}
