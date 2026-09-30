package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import systems.montara.flightpointer.model.Units
import kotlin.math.PI
import kotlin.math.tan
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VisibilityTest {
    private val observer = observerAt(azimuthDegrees = 0.0, elevationDegrees = 45.0)

    /**
     * 10 km north at 10 km up: about 45 degrees above the horizon, 14 km slant range.
     *
     * An A320 unless told otherwise, so that the cone, sorting and cap tests
     * exercise only what they are about and never trip over the size rule.
     */
    private fun overheadish(
        bearingDegrees: Double,
        hex: String,
        typeCode: String? = "A320",
    ): Traffic = trafficOf(fixAt(bearingDegrees, 10_000.0, 10_000.0, groundSpeedMps = 0.0), hex, typeCode)

    private fun aircraft(typeCode: String?): Aircraft =
        Aircraft(hex = IcaoHex("400001"), typeCode = typeCode)

    /** The slant range at which [lengthMeters] subtends exactly the threshold. */
    private fun thresholdRange(lengthMeters: Double): Double =
        lengthMeters / tan(Visibility.MIN_ANGULAR_SIZE_ARCMINUTES / 60.0 * PI / 180.0)

    @Test
    fun `constants are the documented tuning values`() {
        assertEquals(25.0, Visibility.QUERY_RADIUS_NM)
        assertEquals(2.0, Visibility.MIN_ANGULAR_SIZE_ARCMINUTES)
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
    fun `angular size is the arctangent of length over range in arcminutes`() {
        // 37.57 m at 37.57 km is one milliradian, and a milliradian is 3.4377 arcminutes.
        assertEquals(3.43775, Visibility.angularSizeArcminutes(37.57, 37_570.0), 1e-5)
        // Halving the range doubles the angle, to within the small-angle error.
        assertEquals(6.87549, Visibility.angularSizeArcminutes(37.57, 18_785.0), 1e-5)
    }

    @Test
    fun `the Citation from the first field test is no longer claimed to be visible`() {
        // The real sighting: a Cessna 525 CitationJet, 33 km slant range, 9600 m up.
        val citation = aircraft("C525")
        val sky = SkyPosition(azimuthDegrees = 0.0, elevationDegrees = 17.0, slantRangeMeters = 33_000.0)
        assertTrue(sky.elevationDegrees > Visibility.MIN_ELEVATION_DEGREES, "the old elevation rule let it through")
        assertTrue(sky.slantRangeMeters < Visibility.MAX_SLANT_RANGE_METERS, "the old range rule let it through")
        assertTrue(
            Visibility.angularSizeArcminutes(AircraftSize.lengthMeters(citation), sky.slantRangeMeters) < 1.5,
            "a 13 m jet at 33 km is under 1.5 arcminutes",
        )
        assertFalse(Visibility.isWorthShowing(citation, sky))
    }

    @Test
    fun `an A320 at the same range as the field test Citation is still shown`() {
        val sky = SkyPosition(azimuthDegrees = 0.0, elevationDegrees = 17.0, slantRangeMeters = 33_000.0)
        assertTrue(Visibility.isWorthShowing(aircraft("A320"), sky))
    }

    @Test
    fun `at the angular size threshold a Citation is shown and a hair beyond it is not`() {
        val citation = aircraft("C525")
        val length = AircraftSize.lengthMeters(citation)
        val boundary = thresholdRange(length)
        assertTrue(boundary < Visibility.MAX_SLANT_RANGE_METERS, "the backstop must not be what decides this test")
        assertEquals(Visibility.MIN_ANGULAR_SIZE_ARCMINUTES, Visibility.angularSizeArcminutes(length, boundary), 1e-9)
        assertTrue(Visibility.isWorthShowing(citation, SkyPosition(0.0, 45.0, boundary * (1.0 - 1e-9))))
        assertFalse(Visibility.isWorthShowing(citation, SkyPosition(0.0, 45.0, boundary * (1.0 + 1e-9))))
    }

    @Test
    fun `an A380 well beyond the backstop is dropped even though it is big enough to see`() {
        val a380 = aircraft("A388")
        val range = 60_000.0
        assertTrue(
            Visibility.angularSizeArcminutes(AircraftSize.lengthMeters(a380), range) >
                Visibility.MIN_ANGULAR_SIZE_ARCMINUTES,
            "an A380 at 60 km passes the angular rule, so only the backstop can stop it",
        )
        assertFalse(Visibility.isWorthShowing(a380, SkyPosition(0.0, 20.0, range)))
    }

    @Test
    fun `an unknown type code is sized by the default and cut off accordingly`() {
        val unknown = aircraft(null)
        val boundary = thresholdRange(AircraftSize.DEFAULT_LENGTH_METERS)
        assertTrue(Visibility.isWorthShowing(unknown, SkyPosition(0.0, 45.0, boundary * 0.9)))
        assertFalse(Visibility.isWorthShowing(unknown, SkyPosition(0.0, 45.0, boundary * 1.1)))
    }

    @Test
    fun `a helicopter close in is shown but the same one far out is not`() {
        val heli = aircraft("EC35")
        assertTrue(Visibility.isWorthShowing(heli, SkyPosition(0.0, 30.0, 3_000.0)))
        // The old flat 40 km rule would have drawn a bubble here.
        assertFalse(Visibility.isWorthShowing(heli, SkyPosition(0.0, 30.0, 35_000.0)))
    }

    @Test
    fun `worth showing at the exact elevation floor but not below it`() {
        val a320 = aircraft("A320")
        assertTrue(Visibility.isWorthShowing(a320, SkyPosition(0.0, 10.0, 20_000.0)))
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, 9.999, 20_000.0)))
    }

    @Test
    fun `worth showing at the exact range limit but not beyond it`() {
        val a320 = aircraft("A320")
        assertTrue(
            Visibility.angularSizeArcminutes(AircraftSize.lengthMeters(a320), Visibility.MAX_SLANT_RANGE_METERS) >
                Visibility.MIN_ANGULAR_SIZE_ARCMINUTES,
            "an A320 is still resolvable at the backstop, so the backstop is what binds here",
        )
        assertTrue(Visibility.isWorthShowing(a320, SkyPosition(0.0, 45.0, 40_000.0)))
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, 45.0, 40_000.001)))
    }

    @Test
    fun `anything below the horizon is not worth showing`() {
        val a320 = aircraft("A320")
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, -0.5, 5_000.0)))
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, -90.0, 5_000.0)))
    }

    @Test
    fun `no traffic gives no candidates`() {
        assertEquals(emptyList(), Visibility.candidates(emptyList(), observer, 0.0))
    }

    @Test
    fun `candidates carry the angular size they were judged by`() {
        val traffic = overheadish(0.0, "400011")
        val sky = SkyGeometry.project(traffic, observerAt(), 0.0)
        val aimed = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        val candidate = Visibility.candidates(listOf(traffic), aimed, 0.0).single()
        assertEquals(
            Visibility.angularSizeArcminutes(AircraftSize.lengthMeters(traffic.aircraft), sky.slantRangeMeters),
            candidate.angularSizeArcminutes,
            1e-9,
        )
        assertTrue(candidate.angularSizeArcminutes > Visibility.MIN_ANGULAR_SIZE_ARCMINUTES)
    }

    @Test
    fun `a business jet is dropped where an airliner beside it is kept`() {
        // Same patch of sky, same range: only the airframe differs.
        val fix = fixAt(0.0, 31_573.0, 9_600.0, groundSpeedMps = 0.0)
        val citation = trafficOf(fix, hex = "400030", typeCode = "C525")
        val airliner = trafficOf(fix, hex = "400031", typeCode = "A320")
        val sky = SkyGeometry.project(airliner, observerAt(), 0.0)
        val aimed = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(
            listOf("400031"),
            Visibility.candidates(listOf(citation, airliner), aimed, 0.0).map { it.traffic.aircraft.hex.value },
        )
    }

    @Test
    fun `traffic below the elevation floor is dropped`() {
        // 30 km away at 3 km up is about 5.6 degrees up: rooftops, not sky.
        val low = trafficOf(fixAt(0.0, 30_000.0, 3_000.0, groundSpeedMps = 0.0), typeCode = "A320")
        val sky = SkyGeometry.project(low, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees < Visibility.MIN_ELEVATION_DEGREES)
        assertTrue(sky.slantRangeMeters < Visibility.MAX_SLANT_RANGE_METERS)
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(low), pointedAtIt, 0.0))
    }

    @Test
    fun `traffic below the horizon is dropped`() {
        val under = trafficOf(fixAt(0.0, 30_000.0, 0.0, groundSpeedMps = 0.0), typeCode = "A320")
        val sky = SkyGeometry.project(under, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees < 0.0)
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(under), pointedAtIt, 0.0))
    }

    @Test
    fun `traffic beyond the slant range limit is dropped even when high in the sky`() {
        // 45 km away at 12 km up: 14 degrees up, so the elevation rule lets it
        // through, and an A380 is still resolvable there, so the backstop is the
        // only thing that can drop it.
        val far = trafficOf(fixAt(0.0, 45_000.0, 12_000.0, groundSpeedMps = 0.0), typeCode = "A388")
        val sky = SkyGeometry.project(far, observerAt(), 0.0)
        assertTrue(sky.elevationDegrees > Visibility.MIN_ELEVATION_DEGREES, "got ${sky.elevationDegrees}")
        assertTrue(sky.slantRangeMeters > Visibility.MAX_SLANT_RANGE_METERS)
        assertTrue(
            Visibility.angularSizeArcminutes(AircraftSize.lengthMeters(far.aircraft), sky.slantRangeMeters) >
                Visibility.MIN_ANGULAR_SIZE_ARCMINUTES,
        )
        val pointedAtIt = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(far), pointedAtIt, 0.0))
    }

    // --- wider ranges ------------------------------------------------------

    @Test
    fun `every range queries further than it shows, by more than the re-poll distance`() {
        for (range in ViewRange.entries) {
            assertTrue(
                range.queryRadiusMeters - range.maxSlantRangeMeters > 5_000.0,
                "$range leaves no slack for the observer moving between polls",
            )
        }
    }

    @Test
    fun `the default range is the visibility rule the app has always used`() {
        assertEquals(ViewRange.VISIBLE, ViewRange.DEFAULT)
        assertEquals(Visibility.MAX_SLANT_RANGE_METERS, ViewRange.VISIBLE.maxSlantRangeMeters)
        assertEquals(Visibility.MIN_ELEVATION_DEGREES, ViewRange.VISIBLE.minElevationDegrees)
        assertTrue(ViewRange.VISIBLE.requireVisibleSize)
        assertEquals(Units.nauticalMilesToMeters(Visibility.QUERY_RADIUS_NM), ViewRange.VISIBLE.queryRadiusMeters)
    }

    @Test
    fun `a wider range shows the field test Citation, because it is no longer asking about eyesight`() {
        val citation = aircraft("C525")
        val sky = SkyPosition(azimuthDegrees = 0.0, elevationDegrees = 17.0, slantRangeMeters = 33_000.0)
        assertFalse(Visibility.isWorthShowing(citation, sky, ViewRange.VISIBLE))
        assertTrue(Visibility.isWorthShowing(citation, sky, ViewRange.WIDE))
    }

    @Test
    fun `each range has its own backstop`() {
        val a320 = aircraft("A320")
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, 5.0, 70_000.0), ViewRange.VISIBLE))
        assertTrue(Visibility.isWorthShowing(a320, SkyPosition(0.0, 5.0, 70_000.0), ViewRange.WIDE))
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, 5.0, 80_001.0), ViewRange.WIDE))
        assertTrue(Visibility.isWorthShowing(a320, SkyPosition(0.0, 5.0, 80_001.0), ViewRange.FAR))
        assertFalse(Visibility.isWorthShowing(a320, SkyPosition(0.0, 5.0, 150_001.0), ViewRange.FAR))
    }

    @Test
    fun `an airliner cruising at the edge of each wider range clears that range's horizon`() {
        // Otherwise the range would be a number on a button and nothing more:
        // curvature sinks a distant aircraft towards the horizon faster than the
        // distance alone suggests.
        for (range in listOf(ViewRange.WIDE, ViewRange.FAR)) {
            val groundMeters = range.maxSlantRangeMeters * 0.95
            val cruiser = trafficOf(fixAt(0.0, groundMeters, 11_000.0, groundSpeedMps = 0.0), typeCode = "A320")
            val sky = SkyGeometry.project(cruiser, observerAt(), 0.0)
            assertTrue(sky.slantRangeMeters <= range.maxSlantRangeMeters, "$range: got ${sky.slantRangeMeters}")
            assertTrue(Visibility.isWorthShowing(cruiser.aircraft, sky, range), "$range: ${sky.elevationDegrees}°")
        }
    }

    @Test
    fun `candidates honours the range it is given`() {
        val far = trafficOf(fixAt(0.0, 60_000.0, 11_000.0, groundSpeedMps = 0.0), typeCode = "A320")
        val sky = SkyGeometry.project(far, observerAt(), 0.0)
        val aimed = observerAt(azimuthDegrees = sky.azimuthDegrees, elevationDegrees = sky.elevationDegrees)
        assertEquals(emptyList(), Visibility.candidates(listOf(far), aimed, 0.0))
        assertEquals(1, Visibility.candidates(listOf(far), aimed, 0.0, range = ViewRange.WIDE).size)
    }

    @Test
    fun `traffic outside the pointing cone is dropped`() {
        val behind = overheadish(180.0, "400010")
        assertTrue(Visibility.isWorthShowing(behind.aircraft, SkyGeometry.project(behind, observer, 0.0)))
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
        val traffic = trafficOf(
            fixAt(0.0, 10_000.0, 10_000.0, trackDegrees = 90.0, groundSpeedMps = 250.0),
            typeCode = "A320",
        )
        val now = Visibility.candidates(listOf(traffic), observer, 0.0)
        val later = Visibility.candidates(listOf(traffic), observer, 60.0)
        assertEquals(1, now.size)
        assertEquals(0, later.size, "the plane should have flown out of the cone")
    }
}
