package systems.montara.flightpointer.ui

import systems.montara.flightpointer.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The arithmetic behind the arrow that turns.
 *
 * Only the pure half is exercised here — anything needing [android.content.res.Resources]
 * needs a device — but the pure half is where the bugs live: a subtraction that
 * wraps at 360, and a sign that decides whether the app says left when it means
 * right.
 */
class ReadoutsTest {

    // ---- relativeTurn ----

    @Test
    fun `an aircraft to the right of where the phone points is a positive turn`() {
        assertEquals(32.0, Readouts.relativeTurn(47.0, 15.0), TOLERANCE)
    }

    @Test
    fun `an aircraft to the left is a negative turn`() {
        assertEquals(-32.0, Readouts.relativeTurn(15.0, 47.0), TOLERANCE)
    }

    @Test
    fun `facing the aircraft is no turn at all`() {
        assertEquals(0.0, Readouts.relativeTurn(211.0, 211.0), TOLERANCE)
    }

    /** The bug this function exists to avoid: 350 to 010 is 20° right, not 340° right. */
    @Test
    fun `a turn across north stays small`() {
        assertEquals(20.0, Readouts.relativeTurn(10.0, 350.0), TOLERANCE)
        assertEquals(-20.0, Readouts.relativeTurn(350.0, 10.0), TOLERANCE)
    }

    @Test
    fun `dead astern is the positive end of the range, and a hair past it is negative`() {
        assertEquals(180.0, Readouts.relativeTurn(180.0, 0.0), TOLERANCE)
        assertEquals(-179.0, Readouts.relativeTurn(181.0, 0.0), TOLERANCE)
        assertEquals(179.0, Readouts.relativeTurn(179.0, 0.0), TOLERANCE)
    }

    @Test
    fun `angles outside zero to 360 are normalised rather than trusted`() {
        assertEquals(30.0, Readouts.relativeTurn(390.0, 0.0), TOLERANCE)
        assertEquals(30.0, Readouts.relativeTurn(30.0, 720.0), TOLERANCE)
        assertEquals(-30.0, Readouts.relativeTurn(-30.0, 0.0), TOLERANCE)
    }

    @Test
    fun `every turn lands inside the half-open range`() {
        var bearing = 0.0
        while (bearing < 360.0) {
            val turn = Readouts.relativeTurn(bearing, 137.0)
            assertTrue(turn > -180.0 && turn <= 180.0, "bearing $bearing gave $turn")
            bearing += 0.5
        }
    }

    // ---- turnPhrase ----

    @Test
    fun `small turns are not claimed to be straight ahead beyond the band`() {
        assertEquals(R.string.turn_ahead, Readouts.turnPhrase(0.0))
        assertEquals(R.string.turn_ahead, Readouts.turnPhrase(10.0))
        assertEquals(R.string.turn_ahead, Readouts.turnPhrase(-10.0))
        assertEquals(R.string.turn_slight_right, Readouts.turnPhrase(10.5))
        assertEquals(R.string.turn_slight_left, Readouts.turnPhrase(-10.5))
    }

    @Test
    fun `each band ends where the next begins`() {
        assertEquals(R.string.turn_slight_right, Readouts.turnPhrase(40.0))
        assertEquals(R.string.turn_right, Readouts.turnPhrase(40.5))
        assertEquals(R.string.turn_right, Readouts.turnPhrase(100.0))
        assertEquals(R.string.turn_behind_right, Readouts.turnPhrase(100.5))
        assertEquals(R.string.turn_behind_right, Readouts.turnPhrase(160.0))
        assertEquals(R.string.turn_behind, Readouts.turnPhrase(160.5))
    }

    @Test
    fun `dead astern picks no side, from either sign`() {
        assertEquals(R.string.turn_behind, Readouts.turnPhrase(180.0))
        assertEquals(R.string.turn_behind, Readouts.turnPhrase(-180.0))
    }

    /** Saying left when it means right is the one failure a user cannot recover from. */
    @Test
    fun `left and right are mirror images at every angle`() {
        val mirrors = mapOf(
            R.string.turn_slight_right to R.string.turn_slight_left,
            R.string.turn_right to R.string.turn_left,
            R.string.turn_behind_right to R.string.turn_behind_left,
        )
        var turn = 0.5
        while (turn < 180.0) {
            val right = Readouts.turnPhrase(turn)
            val left = Readouts.turnPhrase(-turn)
            val expected = mirrors[right] ?: right
            assertEquals(expected, left, "turn $turn mirrored wrongly")
            turn += 0.5
        }
    }

    private companion object {
        const val TOLERANCE: Double = 1e-9
    }
}
