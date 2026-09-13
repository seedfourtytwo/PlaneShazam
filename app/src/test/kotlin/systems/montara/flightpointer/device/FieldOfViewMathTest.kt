package systems.montara.flightpointer.device

import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldOfViewMathTest {
    // A convenient fiction: an 8 mm by 6 mm sensor (4:3) behind a 6 mm lens.
    // Round numbers make the expected angles checkable by hand.
    private val focalLengthMm = 6.0
    private val sensorWidthMm = 8.0
    private val sensorHeightMm = 6.0

    @Test
    fun `a preview matching the sensor sees the whole sensor`() {
        val fov = crop(previewAspectRatio = 4.0 / 3.0)

        assertEquals(angleFor(8.0), fov.horizontalDegrees, TOLERANCE)
        assertEquals(angleFor(6.0), fov.verticalDegrees, TOLERANCE)
    }

    @Test
    fun `a preview narrower than the sensor keeps the full height and loses width`() {
        // Square preview on a 4:3 sensor: the full 6 mm of height survives and
        // the width is cut from 8 mm to 6 mm.
        val fov = crop(previewAspectRatio = 1.0)

        assertEquals(angleFor(6.0), fov.horizontalDegrees, TOLERANCE)
        assertEquals(angleFor(6.0), fov.verticalDegrees, TOLERANCE)
        // The trap this arithmetic exists to avoid: taking the full-sensor
        // horizontal FOV here would overstate it by more than 13 degrees.
        assertTrue(
            fov.horizontalDegrees < angleFor(8.0) - 13.0,
            "cropped horizontal FOV ${fov.horizontalDegrees} should be well under ${angleFor(8.0)}",
        )
    }

    @Test
    fun `a preview wider than the sensor keeps the full width and loses height`() {
        // 2:1 preview on a 4:3 sensor: the full 8 mm of width survives and the
        // height is cut from 6 mm to 4 mm.
        val fov = crop(previewAspectRatio = 2.0)

        assertEquals(angleFor(8.0), fov.horizontalDegrees, TOLERANCE)
        assertEquals(angleFor(4.0), fov.verticalDegrees, TOLERANCE)
    }

    @Test
    fun `the cropped field of view never exceeds the full sensor's`() {
        for (aspect in listOf(0.4, 0.75, 1.0, 1.333, 1.778, 2.5, 10.0)) {
            val fov = crop(previewAspectRatio = aspect)
            assertTrue(fov.horizontalDegrees <= angleFor(8.0) + TOLERANCE, "horizontal at $aspect")
            assertTrue(fov.verticalDegrees <= angleFor(6.0) + TOLERANCE, "vertical at $aspect")
        }
    }

    @Test
    fun `a longer lens sees less`() {
        val wide = FieldOfViewMath.croppedFieldOfView(4.0, sensorWidthMm, sensorHeightMm, 4.0 / 3.0)
        val tele = FieldOfViewMath.croppedFieldOfView(12.0, sensorWidthMm, sensorHeightMm, 4.0 / 3.0)

        assertTrue(tele.horizontalDegrees < wide.horizontalDegrees)
    }

    @Test
    fun `nonsense inputs are rejected rather than producing a plausible angle`() {
        assertFailsWith<IllegalArgumentException> { crop(previewAspectRatio = 0.0) }
        assertFailsWith<IllegalArgumentException> { crop(previewAspectRatio = Double.NaN) }
        assertFailsWith<IllegalArgumentException> {
            FieldOfViewMath.croppedFieldOfView(0.0, sensorWidthMm, sensorHeightMm, 1.0)
        }
    }

    // ---- screen orientation ----

    @Test
    fun `a rotated sensor swaps the aspect ratio and swaps the angles back`() {
        // A Pixel back sensor reports SENSOR_ORIENTATION 90, so a tall portrait
        // preview is a *narrow* crop of the sensor's width. Horizontal on screen
        // therefore corresponds to the sensor's height axis.
        val previewAspectRatio = 9.0 / 16.0
        val portrait = FieldOfViewMath.previewFieldOfView(
            focalLengthMm = focalLengthMm,
            activeWidthMm = sensorWidthMm,
            activeHeightMm = sensorHeightMm,
            previewAspectRatio = previewAspectRatio,
            sensorOrientationDegrees = 90,
        )

        // In the sensor's frame the preview is 16:9, wider than 4:3, so the full
        // 8 mm width survives and the height is cut to 8 * 9/16 = 4.5 mm.
        assertEquals(angleFor(4.5), portrait.horizontalDegrees, TOLERANCE)
        assertEquals(angleFor(8.0), portrait.verticalDegrees, TOLERANCE)
        assertTrue(portrait.verticalDegrees > portrait.horizontalDegrees)
    }

    @Test
    fun `270 degrees of sensor orientation crops the same as 90`() {
        val at90 = preview(sensorOrientationDegrees = 90)
        val at270 = preview(sensorOrientationDegrees = 270)

        assertEquals(at90, at270)
    }

    @Test
    fun `an unrotated sensor is left alone`() {
        val previewAspectRatio = 16.0 / 9.0
        val fov = FieldOfViewMath.previewFieldOfView(
            focalLengthMm = focalLengthMm,
            activeWidthMm = sensorWidthMm,
            activeHeightMm = sensorHeightMm,
            previewAspectRatio = previewAspectRatio,
            sensorOrientationDegrees = 0,
        )

        assertEquals(crop(previewAspectRatio), fov)
        assertEquals(preview(sensorOrientationDegrees = 180), fov)
    }

    // ---- active array scaling ----

    @Test
    fun `the active array's physical size is scaled by the pixel pitch`() {
        // A 4080-pixel-wide active array inside a 4096-pixel array on a 8 mm die.
        assertEquals(
            8.0 * 4080.0 / 4096.0,
            FieldOfViewMath.activeAreaMillimetres(8.0, 4096, 4080),
            1e-12,
        )
    }

    @Test
    fun `an active array equal to the pixel array is unchanged`() {
        assertEquals(8.0, FieldOfViewMath.activeAreaMillimetres(8.0, 4096, 4096), 1e-12)
    }

    @Test
    fun `zero-sized arrays are rejected`() {
        assertFailsWith<IllegalArgumentException> { FieldOfViewMath.activeAreaMillimetres(8.0, 0, 4080) }
        assertFailsWith<IllegalArgumentException> { FieldOfViewMath.activeAreaMillimetres(0.0, 4096, 4080) }
    }

    // ---- focal length choice ----

    @Test
    fun `a single focal length is used as is`() {
        assertEquals(6.9, FieldOfViewMath.defaultFocalLengthMm(floatArrayOf(6.9f))!!, 1e-6)
    }

    @Test
    fun `the first usable focal length wins when a lens advertises several`() {
        assertEquals(6.9, FieldOfViewMath.defaultFocalLengthMm(floatArrayOf(6.9f, 2.2f, 11.0f))!!, 1e-6)
    }

    @Test
    fun `missing or unusable focal lengths give null rather than a guess`() {
        assertNull(FieldOfViewMath.defaultFocalLengthMm(null))
        assertNull(FieldOfViewMath.defaultFocalLengthMm(floatArrayOf()))
        assertNull(FieldOfViewMath.defaultFocalLengthMm(floatArrayOf(0f, -1f)))
    }

    private fun crop(previewAspectRatio: Double) =
        FieldOfViewMath.croppedFieldOfView(
            focalLengthMm = focalLengthMm,
            sensorWidthMm = sensorWidthMm,
            sensorHeightMm = sensorHeightMm,
            previewAspectRatio = previewAspectRatio,
        )

    private fun preview(sensorOrientationDegrees: Int) =
        FieldOfViewMath.previewFieldOfView(
            focalLengthMm = focalLengthMm,
            activeWidthMm = sensorWidthMm,
            activeHeightMm = sensorHeightMm,
            previewAspectRatio = 16.0 / 9.0,
            sensorOrientationDegrees = sensorOrientationDegrees,
        )

    /** The angle subtended by a [dimensionMm] strip of sensor through the test lens. */
    private fun angleFor(dimensionMm: Double): Double =
        2.0 * atan(dimensionMm / 2.0 / focalLengthMm) * 180.0 / Math.PI

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
