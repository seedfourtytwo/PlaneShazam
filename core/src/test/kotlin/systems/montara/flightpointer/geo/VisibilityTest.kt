package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import systems.montara.flightpointer.model.Units
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibilityTest {
    private val observer = observerAt(azimuthDegrees = 0.0, elevationDegrees = 45.0)

    /** 10 km north at 10 km up: about 45 degrees above the horizon, 14 km slant range. */
    private fun overheadish(
        bearingDegrees: Double,
        hex: String,
    ): Traffic = trafficOf(fixAt(bearingDegrees, 10_000.0, 10_000.0, groundSpeedMps = 0.0), hex)

    @Test
    fun `constants are the documented tuning values`() {
        assertEquals(25.0, Visibility.QUERY_RADIUS_NM)
        assertEquals(40_000.0, Visibility.MAX_SLANT_RANGE_METERS)
        assertEquals(10.0, Visibility.MIN_ELEVATION_DEGREES)
        assertEquals(24, Visibility.MAX_TRACKED)
    }

    @Test
    fun `the query radius covers more ground than the display range so nothing pops in late`() {
        assertTrue(
            Units.nauticalMilesToMeters(Visibility.QUERY_RADIUS_NM) > Visibility.MAX_SLANT_RANGE_METERS,
            "query radius must exceed the slant range cut-off",
        )
    }

    @Test
    fun `worth showing at the exact elevation floor but not below it`() {
        assertTrue(Visibility.isWorthShowing(SkyPosition(0.0, 10.0, 20_000.0)))
        assertFalse(Visibility.isWorthShowing(SkyPosition(0.0, 9.999, 20_000.0)))
    }

    @Test
    fun `worth showing at the exact range limit but not beyond it`() {
        assertTrue(Visibility.isWorthShowing(SkyPosition(0.0, 45.0, 40_000.0)))
        assertFalse(Visibility.isWorthShowing(SkyPosition(0.0, 45.0, 40_000.001)))
    }

    @Test
    fun `anything below the horizon is not worth showing`() {
        assertFalse(Visibility.isWorthShowing(SkyPosition(0.0, -0.5, 5_000.0)))
        assertFalse(Visibility.isWorthShowing(SkyPosition(0.0, -90.0, 5_000.0)))
    }

    @Test
    fun `no traffic gives no candidates`() {
        assertEquals(emptyList(), Visibility.candidates(emptyList(), observer, 0.0))
    }

    @Test
    fun `traffic below the elevation floor is dropped`() {
        // 30 km away at 3 km up is about 5.6 degrees up: rooftops, not sky.
        val low = trafficOf(fixAt(0.0, 30_000.0, 3_000.0, groundSpeedMps = 0.0))
        val sky = SkyGeometry.project(low, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees < Visibility.MIN_ELEVATION_DEGREES)
        assertTrue(sky.slantRangeMeters < Visibility.MAX_SLANT_RANGE_METERS)
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(low), pointedAtIt, 0.0))
    }

    @Test
    fun `traffic below the horizon is dropped`() {
        val under = trafficOf(fixAt(0.0, 30_000.0, 0.0, groundSpeedMps = 0.0))
        val sky = SkyGeometry.project(under, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees < 0.0)
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(under), pointedAtIt, 0.0))
    }

    @Test
    fun `traffic beyond the slant range limit is dropped even when high in the sky`() {
        // 45 km away at 12 km up: 14 degrees up, so the elevation rule lets it through.
        val far = trafficOf(fixAt(0.0, 45_000.0, 12_000.0, groundSpeedMps = 0.0))
        val sky = SkyGeometry.project(far, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees > Visibility.MIN_ELEVATION_DEGREES, "got ${sky.elevationDegrees}")
        assertTrue(sky.slantRangeMeters > Visibility.MAX_SLANT_RANGE_METERS)
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(far), pointedAtIt, 0.0))
    }

    @Test
    fun `traffic outside the pointing cone is dropped`() {
        val behind = overheadish(180.0, "400010")
        assertTrue(Visibility.isWorthShowing(SkyGeometry.project(behind, observer, 0.0)))
        assertEquals(emptyList(), Visibility.candidates(listOf(behind), observer, 0.0))
    }

    @Test
    fun `traffic the phone is pointed straight at has near-zero separation`() {
        val traffic = overheadish(0.0, "400011")
        val sky = SkyGeometry.project(traffic, observerAt(), 0.0)
        val aimed = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        val result = Visibility.candidates(listOf(traffic), aimed, 0.0)
        assertEquals(1, result.size)
        assertEquals(0.0, result.single().separationDegrees, 1e-9)
        assertEquals(traffic, result.single().traffic)
        assertEquals(sky, result.single().sky)
    }

    @Test
    fun `a plane exactly at the cone edge is kept and one a hair outside is not`() {
        val traffic = overheadish(20.0, "400012")
        val sky = SkyGeometry.project(traffic, observer, 0.0)
        val separation =
            SkyGeometry.angularSeparationDegrees(
                SkyGeometry.pointingVector(observer),
                SkyGeometry.directionVector(sky.azimuthDegrees, sky.elevationDegrees),
            )
        assertTrue(separation > 0.0)
        assertEquals(1, Visibility.candidates(listOf(traffic), observer, 0.0, separation).size)
        assertEquals(0, Visibility.candidates(listOf(traffic), observer, 0.0, Math.nextDown(separation)).size)
    }

    @Test
    fun `candidates come back sorted by separation ascending`() {
        val traffic = (1..10).map { overheadish(it.toDouble(), "4000%02d".format(it)) }
        val result = Visibility.candidates(traffic.shuffled(Random(7)), observer, 0.0, coneHalfAngleDegrees = 60.0)
        assertEquals(10, result.size)
        assertEquals(result.map { it.separationDegrees }.sorted(), result.map { it.separationDegrees })
        assertEquals("400001", result.first().traffic.aircraft.hex.value)
        assertEquals("400010", result.last().traffic.aircraft.hex.value)
    }

    @Test
    fun `more qualifying traffic than the cap keeps the closest to centre`() {
        val traffic = (1..30).map { overheadish(it.toDouble(), "4000%02d".format(it)) }
        val result = Visibility.candidates(traffic.shuffled(Random(3)), observer, 0.0, coneHalfAngleDegrees = 60.0)
        assertEquals(Visibility.MAX_TRACKED, result.size)
        assertEquals(
            (1..Visibility.MAX_TRACKED).map { "4000%02d".format(it) },
            result.map { it.traffic.aircraft.hex.value },
        )
    }

    @Test
    fun `the cone half angle defaults to 12 degrees`() {
        // At 45 degrees elevation a bearing offset b costs about b*cos(45) of separation,
        // so bearing 30 is ~21 degrees off centre: outside the default cone, inside a 30 degree one.
        val wide = overheadish(30.0, "400020")
        assertEquals(0, Visibility.candidates(listOf(wide), observer, 0.0).size)
        assertEquals(1, Visibility.candidates(listOf(wide), observer, 0.0, coneHalfAngleDegrees = 30.0).size)
    }

    @Test
    fun `candidates dead-reckon with the elapsed time they are given`() {
        // Flying east at 250 m/s from 10 km north; after 60 s it has swung 56 degrees of bearing.
        val traffic = trafficOf(fixAt(0.0, 10_000.0, 10_000.0, trackDegrees = 90.0, groundSpeedMps = 250.0))
        val now = Visibility.candidates(listOf(traffic), observer, 0.0)
        val later = Visibility.candidates(listOf(traffic), observer, 60.0)
        assertEquals(1, now.size)
        assertEquals(0, later.size, "the plane should have flown out of the cone")
    }
}
