package systems.montara.flightpointer.geo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeodesyTest {
    @Test
    fun `distance between identical points is zero`() {
        assertEquals(0.0, Geodesy.distanceMeters(51.5, -0.12, 51.5, -0.12), 1e-9)
    }

    @Test
    fun `bearing between identical points is defined as zero`() {
        assertEquals(0.0, Geodesy.initialBearingDegrees(51.5, -0.12, 51.5, -0.12), 1e-9)
    }

    @Test
    fun `one degree of latitude is about 111 kilometres`() {
        val d = Geodesy.distanceMeters(0.0, 0.0, 1.0, 0.0)
        // pi * R / 180 for a sphere of radius 6371008.8 m
        assertEquals(111194.9, d, 1.0)
    }

    @Test
    fun `London to Paris is about 344 kilometres`() {
        val d = Geodesy.distanceMeters(51.5074, -0.1278, 48.8566, 2.3522)
        assertEquals(343_770.0, d, 2_000.0)
    }

    @Test
    fun `antipodal points are half the circumference apart`() {
        val d = Geodesy.distanceMeters(10.0, 20.0, -10.0, -160.0)
        assertEquals(Math.PI * Geodesy.EARTH_RADIUS_METERS, d, 1.0)
        assertTrue(d.isFinite())
    }

    @Test
    fun `nearly antipodal points do not produce NaN`() {
        val d = Geodesy.distanceMeters(10.0, 20.0, -10.0 + 1e-12, -160.0 + 1e-12)
        assertTrue(d.isFinite())
    }

    @Test
    fun `bearing due north is zero and due south is 180`() {
        assertEquals(0.0, Geodesy.initialBearingDegrees(0.0, 0.0, 1.0, 0.0), 1e-9)
        assertEquals(180.0, Geodesy.initialBearingDegrees(0.0, 0.0, -1.0, 0.0), 1e-9)
    }

    @Test
    fun `bearing due east is 90 and due west is 270 on the equator`() {
        assertEquals(90.0, Geodesy.initialBearingDegrees(0.0, 0.0, 0.0, 1.0), 1e-9)
        assertEquals(270.0, Geodesy.initialBearingDegrees(0.0, 0.0, 0.0, -1.0), 1e-9)
    }

    @Test
    fun `bearing is always normalised into zero to 360`() {
        val b = Geodesy.initialBearingDegrees(51.0, 0.0, 51.5, -1.0)
        assertTrue(b >= 0.0 && b < 360.0, "bearing $b out of range")
    }

    @Test
    fun `bearing across the antimeridian points east not west`() {
        val b = Geodesy.initialBearingDegrees(0.0, 179.9, 0.0, -179.9)
        assertEquals(90.0, b, 1e-6)
    }

    @Test
    fun `advance by zero seconds does not move`() {
        val p = Geodesy.advance(51.5, -0.12, 90.0, 250.0, 0.0)
        assertEquals(51.5, p.latitude, 1e-12)
        assertEquals(-0.12, p.longitude, 1e-12)
    }

    @Test
    fun `advance at zero speed does not move`() {
        val p = Geodesy.advance(51.5, -0.12, 90.0, 0.0, 60.0)
        assertEquals(51.5, p.latitude, 1e-12)
        assertEquals(-0.12, p.longitude, 1e-12)
    }

    @Test
    fun `advance at negative speed moves backwards along the track`() {
        val forward = Geodesy.advance(0.0, 0.0, 90.0, 250.0, 60.0)
        val backward = Geodesy.advance(0.0, 0.0, 90.0, -250.0, 60.0)
        assertTrue(forward.longitude > 0.0, "forward should go east")
        assertTrue(backward.longitude < 0.0, "backward should go west")
        assertEquals(forward.longitude, -backward.longitude, 1e-9)
    }

    @Test
    fun `advance north covers the expected distance`() {
        val start = Geodesy.advance(0.0, 0.0, 0.0, 250.0, 100.0)
        assertEquals(25_000.0, Geodesy.distanceMeters(0.0, 0.0, start.latitude, start.longitude), 0.5)
        assertEquals(0.0, start.longitude, 1e-9)
    }

    @Test
    fun `advance preserves the initial bearing it was given`() {
        val p = Geodesy.advance(51.5, -0.12, 237.0, 250.0, 120.0)
        assertEquals(237.0, Geodesy.initialBearingDegrees(51.5, -0.12, p.latitude, p.longitude), 1e-6)
    }

    @Test
    fun `advance east across the antimeridian wraps longitude into minus 180 to 180`() {
        val p = Geodesy.advance(0.0, 179.9, 90.0, 250.0, 300.0)
        assertTrue(p.longitude >= -180.0 && p.longitude < 180.0, "longitude ${p.longitude} not normalised")
        assertTrue(p.longitude < 0.0, "should have wrapped to a negative longitude, got ${p.longitude}")
        assertEquals(75_000.0, Geodesy.distanceMeters(0.0, 179.9, p.latitude, p.longitude), 1.0)
    }

    @Test
    fun `advance west across the antimeridian wraps the other way`() {
        val p = Geodesy.advance(0.0, -179.9, 270.0, 250.0, 300.0)
        assertTrue(p.longitude > 0.0, "should have wrapped to a positive longitude, got ${p.longitude}")
        assertEquals(75_000.0, Geodesy.distanceMeters(0.0, -179.9, p.latitude, p.longitude), 1.0)
    }

    @Test
    fun `advance over a pole stays finite`() {
        // Crossing a pole is out of scope, but must never yield NaN.
        val p = Geodesy.advance(89.99, 0.0, 0.0, 300.0, 600.0)
        assertTrue(p.latitude.isFinite() && p.longitude.isFinite())
        assertTrue(abs(p.latitude) <= 90.0, "latitude ${p.latitude} out of range")
        assertTrue(p.longitude >= -180.0 && p.longitude < 180.0)
    }

    @Test
    fun `advance exactly from the north pole stays finite`() {
        val p = Geodesy.advance(90.0, 0.0, 180.0, 250.0, 60.0)
        assertTrue(p.latitude.isFinite() && p.longitude.isFinite())
    }

    @Test
    fun `advance with a track outside zero to 360 is normalised`() {
        val a = Geodesy.advance(0.0, 0.0, 450.0, 250.0, 60.0)
        val b = Geodesy.advance(0.0, 0.0, 90.0, 250.0, 60.0)
        assertEquals(b.latitude, a.latitude, 1e-12)
        assertEquals(b.longitude, a.longitude, 1e-12)
    }
}
