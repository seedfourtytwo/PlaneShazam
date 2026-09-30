package systems.montara.flightpointer.engine

import kotlinx.coroutines.flow.Flow
import systems.montara.flightpointer.geo.AircraftShape
import systems.montara.flightpointer.geo.CameraProjection
import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.geo.ViewRange
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Route

/**
 * The seam between the phone and the logic.
 *
 * Everything here is free of Android types on purpose: the engine that turns
 * sensor readings and traffic into something to draw is pure, and therefore
 * testable on the JVM with fakes. The Android implementations live in the app
 * module and are the only place allowed to know that SensorManager exists.
 */

/**
 * Which way the phone is pointed.
 *
 * @param rotationMatrix maps DEVICE coordinates into world ENU coordinates, so
 *   its columns are the device axes expressed in ENU — column 0 is screen-right,
 *   column 1 screen-up, column 2 out of the screen face, and the rear camera
 *   therefore looks along the negation of column 2. This is the direction
 *   `SensorManager.getRotationMatrixFromVector` already produces, and the
 *   direction [CameraProjection.project] expects, so nothing along the way
 *   should transpose it. An earlier version of this comment said the opposite;
 *   passing the transpose type-checks, runs, and puts every bubble in the wrong
 *   place while looking like a compass fault.
 *
 *   Corrected to TRUE north: Android's rotation vector is referenced to magnetic
 *   north, and the implementation is responsible for adding the local magnetic
 *   declination before handing the matrix over. Getting this wrong is a silent
 *   error of up to twenty degrees.
 */
data class DeviceOrientation(
    val rotationMatrix: Mat3,
    val accuracy: OrientationAccuracy,
)

sealed interface OrientationReading {
    data class Available(val orientation: DeviceOrientation) : OrientationReading

    /**
     * The sensors exist but deliver nothing. On GrapheneOS this is what a denied
     * "Sensors" permission looks like — note that the sensor object itself is
     * still non-null, so only a failed listener registration or a first-event
     * timeout reveals it.
     */
    data object Blocked : OrientationReading

    /** No rotation-vector sensor on this device at all. */
    data object Unavailable : OrientationReading
}

/** Where the observer is. Altitude matters only as a small correction to elevation. */
data class ObserverFix(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val horizontalAccuracyMeters: Double?,
    val ageMillis: Long,
)

sealed interface LocationReading {
    data class Available(val fix: ObserverFix) : LocationReading

    /** Location is on and permitted, but no satellite fix has arrived yet. */
    data object WaitingForFix : LocationReading

    data object PermissionDenied : LocationReading

    /** Location is switched off at the system level. */
    data object ProviderDisabled : LocationReading
}

interface OrientationProvider {
    fun readings(): Flow<OrientationReading>
}

interface LocationProvider {
    fun readings(): Flow<LocationReading>
}

/**
 * The field of view of the *preview surface*, which is usually a centre crop of
 * the sensor and therefore narrower than the lens's full field of view. Deriving
 * it from the sensor size alone overestimates it and pulls every bubble toward
 * the centre of the screen.
 */
interface FieldOfViewProvider {
    suspend fun previewFieldOfView(): CameraProjection.FieldOfView?
}

/**
 * A Candidate with the place on the preview where its bubble belongs.
 *
 * The projection lives here, not in the UI, because it is maths and maths gets
 * tested. The UI only multiplies these normalised coordinates by the size of the
 * surface it is drawing on.
 *
 * @param x 0 at the left edge of the preview, 1 at the right
 * @param y 0 at the top, 1 at the bottom
 * @param inFrame false when the aircraft is off the edge of the preview but
 *   still inside the pointing cone, which happens because the cone is round and
 *   the screen is not
 */
data class ProjectedCandidate(
    val candidate: Candidate,
    val x: Double,
    val y: Double,
    val inFrame: Boolean,
    /**
     * Where this Flight came from and where it is going, once a lookup has
     * returned. Null means not known yet, or not knowable: most private and
     * military callsigns have no published route.
     */
    val route: Route? = null,
    /**
     * Which way the aircraft is flying across the preview, in degrees clockwise
     * from screen-up, so its outline can be drawn nose-first. Null when there
     * is no trustworthy answer: no track, barely moving, or flying almost
     * straight towards or away from the camera.
     */
    val screenHeadingDegrees: Double? = null,
    /** Which outline to draw over it. */
    val shape: AircraftShape = AircraftShape.JET,
)

/** Who to credit for the traffic on screen. adsb.fi's terms require it. */
data class Attribution(
    val name: String,
    val url: String,
)

/**
 * Everything the screen needs, computed fresh each frame.
 *
 * @param inCone what the phone is pointed at, nearest to the centre of the
 *   screen first. More than one entry means the hardware cannot honestly say
 *   which of them you are looking at.
 * @param nearby aircraft that are up there and plausibly visible but outside the
 *   cone. This is what turns an empty screen into a useful one: it can say
 *   "three planes nearby, nearest is behind you".
 */
data class SkyState(
    val status: SkyStatus,
    val inCone: List<ProjectedCandidate> = emptyList(),
    val nearby: List<Candidate> = emptyList(),
    val pinned: IcaoHex? = null,
    val orientationAccuracy: OrientationAccuracy = OrientationAccuracy.UNRELIABLE,
    val attribution: Attribution? = null,
    /**
     * How old the positions on screen are. Aircraft positions arrive every few
     * seconds and are extrapolated in between, so this is never zero; it lets
     * the UI admit to showing a prediction rather than a measurement.
     */
    val positionsAgeMillis: Long? = null,
    /**
     * The true bearing the rear camera currently points along, when it is known.
     *
     * Without it the UI can only state where an aircraft is in absolute terms
     * ("bearing 047") and the user has to do the subtraction themselves while
     * holding a phone up. With it, a direction becomes "turn left", and the arrow
     * moves as they turn — which is the whole point of the arrow.
     */
    val pointingAzimuthDegrees: Double? = null,
    /**
     * How far out this frame looked. An empty sky is only meaningful with its
     * radius attached: "nothing within 40 km" invites looking further, where
     * "nothing within range" leaves the user wondering what the range is.
     */
    val range: ViewRange = ViewRange.DEFAULT,
    /**
     * How far above the horizon the rear camera looks, in degrees: 0 level, 90
     * straight up. Null until the first orientation reading.
     */
    val pointingElevationDegrees: Double? = null,
    /** Where the user is standing, once there is a fix: for the position readout. */
    val observerFix: ObserverFix? = null,
)

/**
 * Why the screen looks the way it does. These are deliberately distinct: an app
 * whose data *is* the product cannot go silent and leave the user guessing
 * whether it is broken, waiting, or simply pointed at empty sky.
 */
sealed interface SkyStatus {
    data object NeedsCameraPermission : SkyStatus

    data object NeedsLocationPermission : SkyStatus

    /** The GrapheneOS "Sensors" toggle, or a missing sensor. */
    data object SensorsBlocked : SkyStatus

    data object LocationDisabled : SkyStatus

    data object WaitingForFix : SkyStatus

    /**
     * No usable network. On GrapheneOS a revoked network permission is reported
     * by the OS as the network being down, so this covers both unless the app's
     * opt-out is honoured.
     */
    data object Offline : SkyStatus

    /** The feed asked us to slow down. Backing off, not broken. */
    data object RateLimited : SkyStatus

    data class ProviderError(val detail: String?) : SkyStatus

    /** Working correctly, pointed at nothing. */
    data class NothingInView(
        val nearbyCount: Int,
        val nearestBearingDegrees: Double?,
    ) : SkyStatus

    data object Tracking : SkyStatus
}
