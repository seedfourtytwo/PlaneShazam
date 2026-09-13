package systems.montara.flightpointer.device

import systems.montara.flightpointer.geo.CameraProjection
import kotlin.math.atan

/**
 * Turning lens and sensor numbers into the field of view of what is actually on
 * screen.
 *
 * Separated from [Camera2FieldOfViewProvider] because the crop arithmetic is the
 * part that is easy to get wrong and impossible to eyeball: an overestimated FOV
 * drags every bubble toward the centre of the frame by a few degrees, which looks
 * like a compass error rather than a maths error.
 */
object FieldOfViewMath {
    private const val RAD_TO_DEG = 180.0 / Math.PI

    /**
     * The physical size, in millimetres, of the sensor's *active* array.
     *
     * `SENSOR_INFO_PHYSICAL_SIZE` describes the full pixel array
     * (`SENSOR_INFO_PIXEL_ARRAY_SIZE`), while images come from the active array,
     * which is a sub-rectangle of it — the difference is the optically black
     * border, typically a few tens of pixels. Scaling by the pixel pitch keeps
     * the two consistent instead of quietly treating them as the same thing.
     */
    fun activeAreaMillimetres(
        physicalMillimetres: Double,
        pixelArrayPixels: Int,
        activeArrayPixels: Int,
    ): Double {
        require(physicalMillimetres > 0.0) { "physical size must be positive, was $physicalMillimetres" }
        require(pixelArrayPixels > 0) { "pixel array size must be positive, was $pixelArrayPixels" }
        require(activeArrayPixels > 0) { "active array size must be positive, was $activeArrayPixels" }
        return physicalMillimetres * activeArrayPixels / pixelArrayPixels
    }

    /**
     * The field of view of the centre crop of a sensor that fits
     * [previewAspectRatio], in the **sensor's own frame**: [sensorWidthMm] runs
     * along the returned horizontal FOV.
     *
     * A preview surface shows a centre crop of the sensor (the FILL_CENTER
     * behaviour a full-screen `PreviewView` uses), so exactly one of the two
     * sensor dimensions survives intact and the other is cut down:
     *
     * - preview *wider* than the sensor (`previewAspectRatio > w/h`): the full
     *   width is kept and the height shrinks to `w / previewAspectRatio`;
     * - preview *narrower*: the full height is kept and the width shrinks to
     *   `h * previewAspectRatio`.
     *
     * Each surviving dimension then becomes an angle through the pinhole model,
     * `fov = 2 * atan(dimension / 2 / focalLength)`. Note that the narrowed
     * dimension's FOV is strictly smaller than the full-sensor one, which is the
     * whole point: taking the full-sensor numbers for a portrait preview
     * overstates the horizontal FOV badly.
     */
    fun croppedFieldOfView(
        focalLengthMm: Double,
        sensorWidthMm: Double,
        sensorHeightMm: Double,
        previewAspectRatio: Double,
    ): CameraProjection.FieldOfView {
        require(focalLengthMm > 0.0) { "focal length must be positive, was $focalLengthMm" }
        require(sensorWidthMm > 0.0) { "sensor width must be positive, was $sensorWidthMm" }
        require(sensorHeightMm > 0.0) { "sensor height must be positive, was $sensorHeightMm" }
        require(previewAspectRatio > 0.0 && previewAspectRatio.isFinite()) {
            "preview aspect ratio must be a positive finite number, was $previewAspectRatio"
        }

        val sensorAspectRatio = sensorWidthMm / sensorHeightMm
        val usedWidthMm: Double
        val usedHeightMm: Double
        if (previewAspectRatio > sensorAspectRatio) {
            usedWidthMm = sensorWidthMm
            usedHeightMm = sensorWidthMm / previewAspectRatio
        } else {
            usedHeightMm = sensorHeightMm
            usedWidthMm = sensorHeightMm * previewAspectRatio
        }

        return CameraProjection.FieldOfView(
            horizontalDegrees = angleAcross(usedWidthMm, focalLengthMm),
            verticalDegrees = angleAcross(usedHeightMm, focalLengthMm),
        )
    }

    /**
     * The field of view of the preview as the *user* sees it, with horizontal
     * meaning "across the screen".
     *
     * [previewAspectRatio] is the visible preview's width divided by its height
     * on screen, so a full-screen portrait preview on a Pixel 9 is about 0.46.
     * [sensorOrientationDegrees] is `SENSOR_ORIENTATION`: 90 or 270 means the
     * sensor's rows run down the screen rather than across it, so the preview's
     * aspect ratio has to be inverted before it is compared against the sensor,
     * and the two resulting angles swapped back afterwards. On a Pixel the back
     * sensor reports 90, so this swap is the normal path, not the exotic one.
     *
     * Caveat worth knowing: this computes the crop straight from the active
     * array, which assumes the preview *stream* CameraX chose still spans the
     * full sensor width — true of the 4:3 and 16:9 streams it picks, and true for
     * any preview taller than 16:9 in sensor terms, which a full-screen portrait
     * preview is. A preview whose visible aspect ratio in sensor terms is
     * narrower than the stream's would be bounded by the stream's own crop
     * instead, and this would then overestimate.
     */
    fun previewFieldOfView(
        focalLengthMm: Double,
        activeWidthMm: Double,
        activeHeightMm: Double,
        previewAspectRatio: Double,
        sensorOrientationDegrees: Int,
    ): CameraProjection.FieldOfView {
        val sensorFrameRotated = Math.floorMod(sensorOrientationDegrees, 180) != 0
        val aspectInSensorFrame = if (sensorFrameRotated) 1.0 / previewAspectRatio else previewAspectRatio
        val inSensorFrame = croppedFieldOfView(
            focalLengthMm = focalLengthMm,
            sensorWidthMm = activeWidthMm,
            sensorHeightMm = activeHeightMm,
            previewAspectRatio = aspectInSensorFrame,
        )
        return if (sensorFrameRotated) {
            CameraProjection.FieldOfView(
                horizontalDegrees = inSensorFrame.verticalDegrees,
                verticalDegrees = inSensorFrame.horizontalDegrees,
            )
        } else {
            inSensorFrame
        }
    }

    /**
     * Which of a camera's [availableFocalLengthsMm] to believe.
     *
     * A logical multi-camera can advertise more than one, and nothing in
     * `CameraCharacteristics` says which one is active at the default 1.0x zoom —
     * that is only knowable from a live capture result. Where there is a choice,
     * the first entry is taken, which is the entry Camera2 implementations list
     * for the default lens; this is a convention, not a guarantee, so it is worth
     * checking against a capture result on a real device rather than trusting.
     * Returns null when the list is empty or contains nothing usable, so the
     * caller can report "unknown" instead of inventing a number.
     */
    fun defaultFocalLengthMm(availableFocalLengthsMm: FloatArray?): Double? =
        availableFocalLengthsMm
            ?.map { it.toDouble() }
            ?.firstOrNull { it > 0.0 && it.isFinite() }

    private fun angleAcross(
        dimensionMm: Double,
        focalLengthMm: Double,
    ): Double = 2.0 * atan(dimensionMm / 2.0 / focalLengthMm) * RAD_TO_DEG
}
