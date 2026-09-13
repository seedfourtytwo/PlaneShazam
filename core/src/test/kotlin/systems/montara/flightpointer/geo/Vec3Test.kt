package systems.montara.flightpointer.geo

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val EPS = 1e-12

class Vec3Test {
    @Test
    fun `plus adds componentwise`() {
        val sum = Vec3(1.0, 2.0, 3.0) + Vec3(-4.0, 0.5, 10.0)
        assertEquals(-3.0, sum.x, EPS)
        assertEquals(2.5, sum.y, EPS)
        assertEquals(13.0, sum.z, EPS)
    }

    @Test
    fun `minus subtracts componentwise`() {
        val diff = Vec3(1.0, 2.0, 3.0) - Vec3(1.0, 1.0, 1.0)
        assertEquals(Vec3(0.0, 1.0, 2.0), diff)
    }

    @Test
    fun `times scales by a scalar including negative and zero`() {
        assertEquals(Vec3(2.0, 4.0, 6.0), Vec3(1.0, 2.0, 3.0) * 2.0)
        assertEquals(Vec3(-1.0, -2.0, -3.0), Vec3(1.0, 2.0, 3.0) * -1.0)
        assertEquals(Vec3(0.0, 0.0, 0.0), Vec3(1.0, 2.0, 3.0) * 0.0)
    }

    @Test
    fun `dot of orthogonal axes is zero and of a vector with itself is length squared`() {
        assertEquals(0.0, Vec3.EAST.dot(Vec3.NORTH), EPS)
        assertEquals(14.0, Vec3(1.0, 2.0, 3.0).dot(Vec3(1.0, 2.0, 3.0)), EPS)
    }

    @Test
    fun `cross follows the right hand rule for ENU axes`() {
        // East x North = Up in a right-handed ENU frame.
        assertEquals(Vec3.UP, Vec3.EAST.cross(Vec3.NORTH))
        assertEquals(Vec3.EAST, Vec3.NORTH.cross(Vec3.UP))
        assertEquals(Vec3.NORTH, Vec3.UP.cross(Vec3.EAST))
    }

    @Test
    fun `cross of parallel vectors is zero`() {
        val v = Vec3(1.0, 2.0, 3.0)
        val c = v.cross(v * 2.0)
        assertEquals(0.0, c.length(), EPS)
    }

    @Test
    fun `cross anticommutes`() {
        val a = Vec3(1.0, -2.0, 0.5)
        val b = Vec3(0.25, 3.0, -7.0)
        assertEquals(a.cross(b) * -1.0, b.cross(a))
    }

    @Test
    fun `length of a 3-4-0 triangle is 5`() {
        assertEquals(5.0, Vec3(3.0, 4.0, 0.0).length(), EPS)
        assertEquals(sqrt(3.0), Vec3(1.0, 1.0, 1.0).length(), EPS)
    }

    @Test
    fun `normalized gives unit length and preserves direction`() {
        val n = Vec3(0.0, 0.0, 7.5).normalized()
        assertEquals(1.0, n.length(), EPS)
        assertEquals(Vec3.UP, n)
    }

    @Test
    fun `normalized of the zero vector returns zero rather than NaN`() {
        val n = Vec3.ZERO.normalized()
        assertEquals(Vec3.ZERO, n)
        assertTrue(n.x.isFinite() && n.y.isFinite() && n.z.isFinite())
    }

    @Test
    fun `normalized survives very small vectors without underflowing to NaN`() {
        val n = Vec3(1e-300, 0.0, 0.0).normalized()
        assertTrue(n.x.isFinite())
        assertEquals(1.0, n.length(), 1e-9)
    }
}
