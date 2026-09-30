package systems.montara.flightpointer.ui

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brightness grid the overlay picks its colours from. The rotation is the
 * part worth pinning down: get it wrong and a mark over bright sky is coloured
 * for the dark ground on the other side of the screen.
 */
class LuminanceGridTest {

    /** A sensor-oriented luma plane, landscape, whose left half is white and right half black. */
    private fun leftWhite(width: Int = 64, height: Int = 48, rowStride: Int = width): ByteBuffer {
        val bytes = ByteArray(rowStride * height)
        for (y in 0 until height) for (x in 0 until width / 2) bytes[y * rowStride + x] = 0xFF.toByte()
        return ByteBuffer.wrap(bytes)
    }

    private fun grid(rotation: Int, rowStride: Int = 64) =
        LuminanceGrid.fromLuma(leftWhite(rowStride = rowStride), 64, 48, rowStride, 1, rotation)

    @Test
    fun `unrotated, left is bright and right is dark`() {
        val g = grid(0)
        assertEquals(1f, g.at(0.05f, 0.5f), 1e-6f)
        assertEquals(0f, g.at(0.95f, 0.5f), 1e-6f)
    }

    @Test
    fun `turned a quarter clockwise, the sensor's left side is at the top`() {
        // The usual case: a back camera on a phone held upright.
        val g = grid(90)
        assertEquals(1f, g.at(0.5f, 0.05f), 1e-6f)
        assertEquals(0f, g.at(0.5f, 0.95f), 1e-6f)
    }

    @Test
    fun `turned half way, left and right swap`() {
        val g = grid(180)
        assertEquals(0f, g.at(0.05f, 0.5f), 1e-6f)
        assertEquals(1f, g.at(0.95f, 0.5f), 1e-6f)
    }

    @Test
    fun `turned three quarters, the sensor's left side is at the bottom`() {
        val g = grid(270)
        assertEquals(0f, g.at(0.5f, 0.05f), 1e-6f)
        assertEquals(1f, g.at(0.5f, 0.95f), 1e-6f)
    }

    @Test
    fun `row padding is skipped, and points off the image read its edge`() {
        val g = grid(0, rowStride = 80)
        assertEquals(1f, g.at(-3f, 0.5f), 1e-6f)
        assertEquals(0f, g.at(4f, 0.5f), 1e-6f)
    }

    @Test
    fun `the boundary reads as the mix of both sides`() {
        val middle = grid(0).at(0.5f, 0.5f)
        assertTrue(middle > 0.2f && middle < 0.8f, "got $middle")
    }

    @Test
    fun `smoothing eases towards the new frame without jumping to it`() {
        val white = LuminanceGrid(2, 2, FloatArray(4) { 1f }, 0)
        val black = LuminanceGrid(2, 2, FloatArray(4) { 0f }, 0)
        val eased = black.smoothedWith(white, keep = 0.6f)
        assertEquals(0.6f, eased.at(0.5f, 0.5f), 1e-6f)
        assertEquals(0f, black.smoothedWith(null).at(0.5f, 0.5f), 1e-6f)
    }
}
