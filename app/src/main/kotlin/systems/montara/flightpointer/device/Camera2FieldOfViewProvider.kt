package systems.montara.flightpointer.device

import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import systems.montara.flightpointer.engine.FieldOfViewProvider
import systems.montara.flightpointer.geo.CameraProjection

/**
 * The field of view of the camera preview, read from the lens rather than
 * assumed.
 *
 * The number that matters is not the lens's field of view but the field of view
 * of the pixels on screen. A full-screen portrait preview is a narrow centre
 * crop of a landscape sensor, so the two differ by a lot — using the full-sensor
 * figure overstates the horizontal FOV and pulls every bubble toward the middle
 * of the frame. The crop arithmetic lives in [FieldOfViewMath], where it is
 * tested; this class only fetches numbers and hands them over.
 *
 * @param previewAspectRatio the visible preview's width divided by its height,
 *   on screen, or null while the preview has not been laid out yet. A function
 *   rather than a value because it is not known when this object is built and can
 *   change if the preview is ever resized.
 */
class Camera2FieldOfViewProvider(
    private val cameraManager: CameraManager?,
    private val previewAspectRatio: () -> Double?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FieldOfViewProvider {
    constructor(
        context: Context,
        previewAspectRatio: () -> Double?,
    ) : this(context.getSystemService(CameraManager::class.java), previewAspectRatio)

    /**
     * Camera characteristics are immutable for the life of the process, so a
     * good read is kept. A failed one is not: the commonest failure is the camera
     * being briefly busy, and caching that would leave the app waiting for a
     * field of view forever. Two threads racing here would do the same work
     * twice and store the same answer, which is not worth a lock.
     */
    @Volatile
    private var cached: LensGeometry? = null

    override suspend fun previewFieldOfView(): CameraProjection.FieldOfView? {
        val aspect = previewAspectRatio()
        if (aspect == null || aspect <= 0.0 || !aspect.isFinite()) return null

        val geometry = withContext(dispatcher) { geometry() } ?: return null

        return FieldOfViewMath.previewFieldOfView(
            focalLengthMm = geometry.focalLengthMm,
            activeWidthMm = geometry.activeWidthMm,
            activeHeightMm = geometry.activeHeightMm,
            previewAspectRatio = aspect,
            sensorOrientationDegrees = geometry.sensorOrientationDegrees,
        )
    }

    private fun geometry(): LensGeometry? {
        cached?.let { return it }
        return readGeometry()?.also { cached = it }
    }

    /**
     * Nulls all the way down on purpose: a missing characteristic means "this
     * device will not tell us", and the contract's answer to that is null, not a
     * plausible-looking guess.
     */
    private fun readGeometry(): LensGeometry? {
        val manager = cameraManager ?: return null
        return try {
            val cameraId = defaultBackCameraId(manager) ?: return null
            val characteristics = manager.getCameraCharacteristics(cameraId)

            val focalLengthMm = FieldOfViewMath.defaultFocalLengthMm(
                characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS),
            ) ?: return null
            val physicalSize =
                characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
            val activeArray =
                characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
            val sensorOrientation =
                characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: return null

            // SENSOR_INFO_PHYSICAL_SIZE describes the full pixel array, so the
            // active array's physical size is that scaled by the pixel pitch.
            // When the pixel array size is missing, the two are treated as equal,
            // which is the usual case to within the optically black border — a
            // fraction of a percent of the width.
            val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val pixelArrayWidth = pixelArray?.width ?: activeArray.width()
            val pixelArrayHeight = pixelArray?.height ?: activeArray.height()

            if (physicalSize.width <= 0f || physicalSize.height <= 0f) return null
            if (activeArray.width() <= 0 || activeArray.height() <= 0) return null
            if (pixelArrayWidth <= 0 || pixelArrayHeight <= 0) return null

            LensGeometry(
                focalLengthMm = focalLengthMm,
                activeWidthMm = FieldOfViewMath.activeAreaMillimetres(
                    physicalMillimetres = physicalSize.width.toDouble(),
                    pixelArrayPixels = pixelArrayWidth,
                    activeArrayPixels = activeArray.width(),
                ),
                activeHeightMm = FieldOfViewMath.activeAreaMillimetres(
                    physicalMillimetres = physicalSize.height.toDouble(),
                    pixelArrayPixels = pixelArrayHeight,
                    activeArrayPixels = activeArray.height(),
                ),
                sensorOrientationDegrees = sensorOrientation,
            )
        } catch (_: CameraAccessException) {
            // Camera in use by another app, or disabled by policy.
            null
        } catch (_: IllegalArgumentException) {
            // The id vanished between listing and querying it.
            null
        }
    }

    private data class LensGeometry(
        val focalLengthMm: Double,
        val activeWidthMm: Double,
        val activeHeightMm: Double,
        val sensorOrientationDegrees: Int,
    )

    private companion object {
        /**
         * The camera a default back-facing CameraX preview will bind to.
         *
         * `CameraSelector.DEFAULT_BACK_CAMERA` filters the platform's camera list
         * by `LENS_FACING_BACK` and takes the first survivor, so the same rule
         * applied to `getCameraIdList()` picks the same device. On a Pixel 9 that
         * is the main logical camera, id "0"; the ultra-wide and telephoto are
         * separate ids further down the list and CameraX will not choose them for
         * a plain back-camera preview.
         *
         * The residual uncertainty is not which camera but which *lens within*
         * it: a logical multi-camera may advertise several focal lengths and
         * nothing in the characteristics says which is active at 1.0x zoom. See
         * [FieldOfViewMath.defaultFocalLengthMm], which takes the first and says
         * so rather than pretending to know.
         */
        fun defaultBackCameraId(manager: CameraManager): String? =
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            }
    }
}
