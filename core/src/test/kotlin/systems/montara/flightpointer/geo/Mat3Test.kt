package systems.montara.flightpointer.geo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Mat3Test {
    /** Quarter turn about the up axis: east -> north, north -> west. */
    private val quarterTurnAboutUp =
        Mat3.ofRowMajor(
            doubleArrayOf(
                0.0, -1.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 0.0, 1.0,
            ),
        )

    @Test
    fun `identity leaves a vector alone`() {
        val v = Vec3(1.0, -2.0, 3.5)
        assertEquals(v, Mat3.IDENTITY * v)
    }

    @Test
    fun `multiplication applies rows to the vector`() {
        assertEquals(Vec3.NORTH, quarterTurnAboutUp * Vec3.EAST)
        assertEquals(Vec3(-1.0, 0.0, 0.0), quarterTurnAboutUp * Vec3.NORTH)
        assertEquals(Vec3.UP, quarterTurnAboutUp * Vec3.UP)
    }

    @Test
    fun `transpose of a rotation is its inverse`() {
        val v = Vec3(0.3, -0.7, 0.64)
        val roundTripped = quarterTurnAboutUp.transpose() * (quarterTurnAboutUp * v)
        assertEquals(v.x, roundTripped.x, 1e-15)
        assertEquals(v.y, roundTripped.y, 1e-15)
        assertEquals(v.z, roundTripped.z, 1e-15)
    }

    @Test
    fun `transpose applied twice is the original`() {
        assertEquals(quarterTurnAboutUp, quarterTurnAboutUp.transpose().transpose())
    }

    @Test
    fun `columns are the images of the basis vectors`() {
        assertEquals(quarterTurnAboutUp * Vec3.EAST, quarterTurnAboutUp.column(0))
        assertEquals(quarterTurnAboutUp * Vec3.NORTH, quarterTurnAboutUp.column(1))
        assertEquals(quarterTurnAboutUp * Vec3.UP, quarterTurnAboutUp.column(2))
    }

    @Test
    fun `column index outside zero to two is rejected`() {
        assertFailsWith<IllegalArgumentException> { Mat3.IDENTITY.column(3) }
        assertFailsWith<IllegalArgumentException> { Mat3.IDENTITY.column(-1) }
    }

    @Test
    fun `ofRowMajor reads the array in row order`() {
        val m = Mat3.ofRowMajor(doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0))
        assertEquals(Vec3(1.0, 4.0, 7.0), m.column(0))
        assertEquals(Vec3(3.0, 6.0, 9.0), m.column(2))
        assertEquals(Vec3(1.0 + 2.0 + 3.0, 4.0 + 5.0 + 6.0, 7.0 + 8.0 + 9.0), m * Vec3(1.0, 1.0, 1.0))
    }

    @Test
    fun `ofRowMajor rejects an array that is not nine long`() {
        assertFailsWith<IllegalArgumentException> { Mat3.ofRowMajor(DoubleArray(8)) }
        assertFailsWith<IllegalArgumentException> { Mat3.ofRowMajor(DoubleArray(10)) }
    }
}
