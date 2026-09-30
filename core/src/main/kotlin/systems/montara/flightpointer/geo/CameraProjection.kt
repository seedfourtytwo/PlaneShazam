package systems.montara.flightpointer.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan

/**
 * Turning a direction in the sky into a place on the camera preview.
 *
 * ## Axis convention
 *
 * The device orientation arrives as a 3x3 rotation matrix in ENU world
 * coordinates — exactly what Android's
 * `SensorManager.getRotationMatrixFromVector` produces. It maps *device*
 * coordinates to *world* coordinates, so its columns are the device axes
 * expressed in ENU:
 *
 * - column 0 = device +x, the short edge of the screen, pointing right
 * - column 1 = device +y, the long edge, pointing up out of the top of the screen
 * - column 2 = device +z, straight out of the *screen* face, towards the user
 *
 * The rear camera looks the other way, along device **-z**. So when the phone is
 * held up with the screen facing the user and the back facing the sky, the
 * camera axis is -z, "right on the preview" is +x and "up on the preview" is +y.
 *
 * Taking the orientation as a matrix rather than as an azimuth/elevation pair is
 * what makes device roll free: rolling the phone rotates columns 0 and 1 about
 * the camera axis, and the arithmetic below picks that up without a special case.
 *
 * Caveat for the caller: Android reports sensor axes relative to the *natural*
 * orientation of the device. If the preview is rendered rotated (a landscape
 * activity on a portrait-natural phone), remap the matrix with
 * `SensorManager.remapCoordinateSystem` before passing it in, or everything will
 * be turned by 90 degrees.
 *
 * ## Projection
 *
 * A perspective (gnomonic) projection, the same one a real lens performs:
 * normalised offset = tan(off-axis angle) / tan(half FOV). A linear
 * angle-to-pixel map is visibly wrong towards the frame edges — at the edge of a
 * 66 degree frame it misplaces a target by several percent of the frame width.
 *
 * Real lenses have barrel distortion on top of this, which the ideal pinhole
 * model does not capture. On a phone's main camera the residual is small; if
 * bubbles drift outwards at the edges in practice, that is the thing to add.
 */
object CameraProjection {
    private const val DEG_TO_RAD = Math.PI / 180.0

    /**
     * The camera's angular field of view. Read from the real camera
     * characteristics at runtime (sensor size and focal length); never assumed,
     * because it varies by device, by lens and with digital zoom and aspect-ratio
     * cropping.
     */
    data class FieldOfView(
        val horizontalDegrees: Double,
        val verticalDegrees: Double,
    ) {
        init {
            require(horizontalDegrees > 0.0 && horizontalDegrees < 180.0) {
                "horizontal FOV must be in (0, 180), was $horizontalDegrees"
            }
            require(verticalDegrees > 0.0 && verticalDegrees < 180.0) {
                "vertical FOV must be in (0, 180), was $verticalDegrees"
            }
        }
    }

    /**
     * A position on the camera preview in normalised coordinates: (0, 0) is the
     * top-left corner, (1, 1) the bottom-right, (0.5, 0.5) the centre.
     *
     * [inFrame] is false when the point falls outside the preview. The
     * coordinates are still returned in that case, so a caller can draw an
     * off-screen hint pointing the user the right way; they are only meaningless
     * when [project] returns null.
     */
    data class ScreenPoint(
        val x: Double,
        val y: Double,
        val inFrame: Boolean,
    )

    /**
     * Where [targetEnu] appears on a preview with the given [fov], for a device
     * held as described by [deviceRotation].
     *
     * Returns null when the target is behind the lens or exactly on its plane,
     * where a perspective projection has no finite answer. Also null for the zero
     * vector, which has no direction.
     *
     * [targetEnu] need not be a unit vector: the projection only uses ratios of
     * its components, so scale cancels.
     */
    fun project(
        targetEnu: Vec3,
        deviceRotation: Mat3,
        fov: FieldOfView,
    ): ScreenPoint? {
        // Device axes in world coordinates. The camera looks along device -z.
        val right = deviceRotation.column(0)
        val up = deviceRotation.column(1)
        val forward = deviceRotation.column(2) * -1.0

        val alongAxis = targetEnu dot forward
        if (!(alongAxis > 0.0)) return null

        // Gnomonic projection: the target's offset on the ideal image plane at
        // unit distance is tan(angle) = (component across the axis) / (component
        // along it). Dividing by tan(half FOV) puts the frame edge at 1.
        val normalizedX = (targetEnu dot right) / alongAxis / tan(fov.horizontalDegrees / 2.0 * DEG_TO_RAD)
        val normalizedY = (targetEnu dot up) / alongAxis / tan(fov.verticalDegrees / 2.0 * DEG_TO_RAD)
        if (!normalizedX.isFinite() || !normalizedY.isFinite()) return null

        return ScreenPoint(
            // Screen x grows right like device +x; screen y grows *down*, so up flips.
            x = 0.5 + 0.5 * normalizedX,
            y = 0.5 - 0.5 * normalizedY,
            inFrame = abs(normalizedX) <= 1.0 && abs(normalizedY) <= 1.0,
        )
    }

    /**
     * Which way something at [targetEnu] moving along [directionEnu] appears to
     * be heading across the preview, in degrees clockwise from screen-up: 0 is
     * towards the top of the screen, 90 towards the right.
     *
     * Found by projecting the target and a point a little way ahead of it and
     * measuring the angle between the two on screen, in pixel-proportional
     * units so a non-square preview does not skew it. Everything the camera
     * does to a direction — roll, perspective, the aircraft being off-axis — is
     * therefore accounted for by the same projection that places the bubble.
     *
     * Null when either point is behind the lens, and when the motion is mostly
     * towards or away from the camera: then the on-screen direction is a few
     * pixels of noise that swings wildly as the phone moves, and drawing a nose
     * on it would be a confident lie. [MIN_FORESHORTENING] is how much of the
     * motion must survive the projection.
     */
    fun screenHeadingDegrees(
        targetEnu: Vec3,
        directionEnu: Vec3,
        deviceRotation: Mat3,
        fov: FieldOfView,
    ): Double? {
        val range = targetEnu.length()
        val along = directionEnu.length()
        if (!(range > 0.0) || !(along > 0.0)) return null
        val step = range * HEADING_STEP
        val ahead = targetEnu + directionEnu * (step / along)

        val here = project(targetEnu, deviceRotation, fov) ?: return null
        val there = project(ahead, deviceRotation, fov) ?: return null

        // Back from normalised coordinates to tangent-plane units, where x and
        // y share a scale: this is what the preview's square pixels show.
        val dx = (there.x - here.x) * 2.0 * tan(fov.horizontalDegrees / 2.0 * DEG_TO_RAD)
        val dy = (there.y - here.y) * 2.0 * tan(fov.verticalDegrees / 2.0 * DEG_TO_RAD)
        if (hypot(dx, dy) < HEADING_STEP * MIN_FORESHORTENING) return null

        // Screen y grows downwards, so "up" is -dy.
        return Geodesy.normalizeDegrees(atan2(dx, -dy) / DEG_TO_RAD)
    }

    /** How far ahead to look, as a fraction of the range: small enough to stay linear. */
    private const val HEADING_STEP = 0.01

    /**
     * Below this fraction of its true length, a step along the track is too
     * foreshortened on screen to give a stable direction.
     */
    const val MIN_FORESHORTENING = 0.25
}
