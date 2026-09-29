package systems.montara.flightpointer.ui

import systems.montara.flightpointer.engine.ProjectedCandidate
import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The pure half of the one aircraft list: what order the rows come in, which kind
 * each row is, and where the collapse falls.
 *
 * All of it is decided without a screen, which is the point — the composable then
 * has nothing left to get wrong but pixels.
 */
class AircraftListTest {

    // ---- order ----

    @Test
    fun `on-screen aircraft come before the ones that need turning towards`() {
        val rows = aircraftRows(
            inCone = listOf(projected("aaa111"), projected("bbb222")),
            nearby = listOf(candidate("ccc333"), candidate("ddd444")),
        )
        assertEquals(
            listOf("aaa111", "bbb222", "ccc333", "ddd444"),
            rows.map { it.candidate.hex.value },
        )
    }

    /** The engine has already sorted both lists. Re-sorting them would undo that. */
    @Test
    fun `the engine's order inside each group is left alone`() {
        val rows = aircraftRows(
            inCone = listOf(projected("far", separation = 5.0), projected("near", separation = 0.4)),
            nearby = listOf(candidate("behind", separation = 170.0), candidate("beside", separation = 40.0)),
        )
        assertEquals(listOf("far", "near", "behind", "beside"), rows.map { it.candidate.hex.value })
    }

    @Test
    fun `an empty sky produces no rows at all`() {
        assertTrue(aircraftRows(inCone = emptyList(), nearby = emptyList()).isEmpty())
    }

    @Test
    fun `either group on its own is a whole list`() {
        assertEquals(1, aircraftRows(listOf(projected("aaa111")), emptyList()).size)
        assertEquals(1, aircraftRows(emptyList(), listOf(candidate("bbb222"))).size)
    }

    // ---- what kind of row ----

    @Test
    fun `an in-cone aircraft with a pixel on the preview is on screen`() {
        val rows = aircraftRows(listOf(projected("aaa111", x = 0.5, y = 0.4, inFrame = true)), emptyList())
        assertEquals(Placement.OnScreen, rows.single().placement)
    }

    @Test
    fun `a nearby aircraft is one to turn towards`() {
        val rows = aircraftRows(emptyList(), listOf(candidate("aaa111")))
        assertEquals(Placement.NeedsTurning, rows.single().placement)
    }

    /**
     * The cone is round and the screen is not, so an aircraft can be aimed at and
     * still have no pixel. The chevron on its row points the way the one in the sky
     * does, which is only true if both measure the angle from the centre the same way.
     */
    @Test
    fun `an aircraft past the edge carries the angle from the centre out to it`() {
        val right = aircraftRows(listOf(projected("r", x = 1.2, y = 0.5, inFrame = false)), emptyList())
        assertEquals(0f, assertIs<Placement.PastTheEdge>(right.single().placement).degrees, TOLERANCE)

        val below = aircraftRows(listOf(projected("d", x = 0.5, y = 1.3, inFrame = false)), emptyList())
        assertEquals(90f, assertIs<Placement.PastTheEdge>(below.single().placement).degrees, TOLERANCE)

        val left = aircraftRows(listOf(projected("l", x = -0.4, y = 0.5, inFrame = false)), emptyList())
        assertEquals(180f, kotlin.math.abs(assertIs<Placement.PastTheEdge>(left.single().placement).degrees), TOLERANCE)

        val above = aircraftRows(listOf(projected("u", x = 0.5, y = -0.2, inFrame = false)), emptyList())
        assertEquals(-90f, assertIs<Placement.PastTheEdge>(above.single().placement).degrees, TOLERANCE)
    }

    /** Dead centre and out of frame cannot happen, but it must not produce NaN if it does. */
    @Test
    fun `an off-frame aircraft exactly at the centre still yields a finite angle`() {
        val rows = aircraftRows(listOf(projected("c", x = 0.5, y = 0.5, inFrame = false)), emptyList())
        val degrees = assertIs<Placement.PastTheEdge>(rows.single().placement).degrees
        assertTrue(degrees.isFinite(), "angle was $degrees")
    }

    /**
     * The engine puts each aircraft in exactly one of the two lists. If that ever
     * stops being true, one row is dropped rather than the list showing an aircraft
     * twice — and, because the rows are keyed by hex, rather than the app crashing
     * over a live camera view.
     */
    @Test
    fun `an aircraft in both lists appears once, as the on-screen one`() {
        val rows = aircraftRows(
            inCone = listOf(projected("aaa111")),
            nearby = listOf(candidate("aaa111"), candidate("bbb222")),
        )
        assertEquals(listOf("aaa111", "bbb222"), rows.map { it.candidate.hex.value })
        assertEquals(Placement.OnScreen, rows.first().placement)
    }

    // ---- where the collapse falls ----

    @Test
    fun `a short list has nothing to hide and so needs no expander`() {
        assertEquals(0, hiddenRowCount(0))
        assertEquals(0, hiddenRowCount(1))
        assertEquals(0, hiddenRowCount(COLLAPSED_ROWS))
    }

    @Test
    fun `one row past the collapse is one row hidden`() {
        assertEquals(1, hiddenRowCount(COLLAPSED_ROWS + 1))
    }

    /** The engine's own ceiling: a full sky is 24 aircraft, 3 shown and 21 behind the control. */
    @Test
    fun `a full sky hides everything past the first three`() {
        assertEquals(21, hiddenRowCount(24))
    }

    // ---- fixtures ----

    private fun projected(
        hex: String,
        x: Double = 0.5,
        y: Double = 0.5,
        inFrame: Boolean = true,
        separation: Double = 1.0,
    ): ProjectedCandidate =
        ProjectedCandidate(candidate = candidate(hex, separation), x = x, y = y, inFrame = inFrame)

    private fun candidate(hex: String, separation: Double = 30.0): Candidate = Candidate(
        traffic = Traffic(
            aircraft = Aircraft(hex = IcaoHex(hex)),
            callsign = Callsign(hex.uppercase()),
            fix = Fix(
                latitude = 48.86,
                longitude = 2.35,
                altitudeMeters = 9_000.0,
                groundSpeedMps = 230.0,
                trackDegrees = 90.0,
                ageSeconds = 2.0,
            ),
        ),
        sky = SkyPosition(azimuthDegrees = 47.0, elevationDegrees = 30.0, slantRangeMeters = 14_000.0),
        separationDegrees = separation,
    )

    private companion object {
        const val TOLERANCE: Float = 0.01f
    }
}
