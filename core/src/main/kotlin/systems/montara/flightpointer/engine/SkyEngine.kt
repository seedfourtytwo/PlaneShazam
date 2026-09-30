package systems.montara.flightpointer.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import systems.montara.flightpointer.geo.AircraftShape
import systems.montara.flightpointer.geo.CameraProjection
import systems.montara.flightpointer.geo.Geodesy
import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.geo.SkyGeometry
import systems.montara.flightpointer.geo.Vec3
import systems.montara.flightpointer.geo.ViewRange
import systems.montara.flightpointer.geo.Visibility
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.net.TrafficResult
import systems.montara.flightpointer.net.TrafficSource
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The whole of PlaneShazam's thinking: sensors and a traffic feed in, one
 * [SkyState] per frame out.
 *
 * Nothing here knows about Android. The UI collects [state] and draws it; the
 * app module's only job is to implement the providers declared in Contracts.kt
 * and to multiply the normalised coordinates by the size of its preview surface.
 *
 * Two different clocks drive the two halves:
 *
 * - the **feed** is polled on a timer, roughly every [POLL_INTERVAL], because
 *   that is as often as it is polite to ask and as often as positions change;
 * - the **screen** is recomputed on every orientation reading, because the phone
 *   moves continuously and a bubble that only moves when a poll lands would
 *   visibly stutter. Each frame dead-reckons every aircraft forward from the
 *   moment its own fix was taken, so between polls the bubbles keep sliding.
 *
 * Work happens only while something is collecting [state]: no collectors, no
 * polling, no sensors, no battery. A camera app that keeps working in a pocket
 * is a bug, not a feature.
 *
 * @param clock any monotonic source of milliseconds. Defaults to [System.nanoTime]
 *   rather than wall-clock time: staleness must not be affected by an NTP step or
 *   a timezone change mid-flight.
 * @param initialRange how far out to look until [setRange] says otherwise.
 */
class SkyEngine(
    private val locationProvider: LocationProvider,
    private val orientationProvider: OrientationProvider,
    private val trafficSource: TrafficSource,
    private val fieldOfViewProvider: FieldOfViewProvider,
    scope: CoroutineScope,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    initialRange: ViewRange = ViewRange.DEFAULT,
) {
    private val pinnedHex = MutableStateFlow<IcaoHex?>(null)

    private val range = MutableStateFlow(initialRange)

    /**
     * What the screen should show. Hot only while collected, and it keeps the
     * last value so a screen rotation does not blank the display.
     */
    val state: StateFlow<SkyState> = states()
        .stateIn(scope, SharingStarted.WhileSubscribed(), SkyState(SkyStatus.WaitingForFix))

    /**
     * Keep [hex]'s bubble open even when the phone drifts off it, which is what
     * makes a tap on a bubble useful — holding a phone still enough to read a
     * label is hard.
     *
     * The pin is dropped by itself as soon as that aircraft stops being
     * something a person could see: gone from the feed, below the horizon-ish
     * cutoff, or too far away. A pin that outlived its aircraft would leave a
     * bubble stuck to the screen with nothing behind it.
     */
    fun pin(hex: IcaoHex) {
        pinnedHex.value = hex
    }

    fun clearPin() {
        pinnedHex.value = null
    }

    /**
     * Pin [hex], or unpin it if it is already the pinned one.
     *
     * The same tap that pins has to be the one that releases: a user who pinned
     * an aircraft by tapping it looks for the way out in the same place.
     */
    fun togglePin(hex: IcaoHex) {
        pinnedHex.value = if (pinnedHex.value == hex) null else hex
    }

    /**
     * Look further out, or less far.
     *
     * Takes effect on the next frame for everything already in the feed, and
     * triggers a fresh poll straight away: a wider range needs a wider circle
     * from the feed, and waiting out the poll interval would leave the user
     * staring at "nothing within 150 km" computed from a 46 km answer.
     */
    fun setRange(value: ViewRange) {
        range.value = value
    }

    /**
     * One flow with everything in it, so that a single subscription starts the
     * location collector, the poll loop and the per-frame projection — and
     * cancelling it stops all three.
     */
    private fun states(): Flow<SkyState> = channelFlow {
        val location = MutableStateFlow<LocationReading>(LocationReading.WaitingForFix)
        val feed = MutableStateFlow(FeedState())

        launch { locationProvider.readings().collect { location.value = it } }
        launch { pollTraffic(location, feed) }

        combine(
            location,
            orientations(),
            feed,
            // Paired only because combine takes five flows at most.
            combine(pinnedHex, range, ::Pair),
            fieldsOfView(),
        ) { fix, orientation, traffic, (pin, reach), fov ->
            frame(fix, orientation, traffic, pin, reach, fov)
        }.collect { send(it) }
    }

    /**
     * Orientation, prefixed with "nothing yet" so the first state can be
     * published before the rotation vector has settled. Until a reading arrives
     * there is no pointing direction, so no aircraft can be *in* the cone, but
     * everything visible can still be reported as [SkyState.nearby].
     */
    private fun orientations(): Flow<OrientationReading?> =
        orientationProvider.readings().onStart<OrientationReading?> { emit(null) }

    /**
     * The preview's field of view, retried until it is known.
     *
     * Deliberately emits nothing until the first attempt has finished: emitting
     * "unknown" first would flash [SkyStatus.NeedsCameraPermission] on every
     * launch before the camera has answered.
     */
    private fun fieldsOfView(): Flow<CameraProjection.FieldOfView?> = flow {
        while (true) {
            val fov = fieldOfViewProvider.previewFieldOfView()
            emit(fov)
            if (fov != null) return@flow
            delay(FOV_RETRY_INTERVAL)
        }
    }

    /**
     * Ask the feed where everything is, about every [POLL_INTERVAL], for as long
     * as there is a fix to ask about.
     *
     * No rate limiting here on purpose: [TrafficSource] enforces the published
     * per-IP limit itself and cools off providers that misbehave, so a second
     * limiter in this loop would only make the two fight.
     */
    private suspend fun pollTraffic(
        location: StateFlow<LocationReading>,
        feed: MutableStateFlow<FeedState>,
    ) {
        while (true) {
            val from = (location.value as? LocationReading.Available)?.fix
            if (from == null) {
                // Nothing to ask about. Wait for a fix rather than polling blind.
                location.first { it is LocationReading.Available }
                continue
            }

            val askedFor = range.value
            val result = trafficSource.trafficNear(from.latitude, from.longitude, askedFor.queryRadiusMeters)
            val at = clock()
            feed.value = when (result) {
                is TrafficResult.Success -> FeedState(result, result, at)
                else -> feed.value.copy(lastResult = result)
            }

            // Wake early if the observer has moved far enough that the circle we
            // asked about no longer covers the sky they can see, or has asked to
            // see a different amount of it.
            withTimeoutOrNull(POLL_INTERVAL) {
                combine(location, range, ::Pair).first { (reading, reach) ->
                    reach != askedFor || (reading is LocationReading.Available && movedFar(from, reading.fix))
                }
            }
        }
    }

    /**
     * One frame: where is everything now, what should be drawn, and which single
     * status explains the screen.
     *
     * The precedence below is the whole of the status contract, in order. It is
     * arranged as "what must the user fix first":
     *
     * 1. [SkyStatus.NeedsCameraPermission] — with no preview there is no surface
     *    to draw a bubble on, so nothing else matters.
     * 2. [SkyStatus.NeedsLocationPermission] — the app cannot place anything in
     *    the sky without knowing where the sky is being looked at from. Above
     *    sensors because it is one tap to fix and by far the commonest denial.
     * 3. [SkyStatus.SensorsBlocked] — a GrapheneOS Sensors denial or no rotation
     *    vector at all. Recoverable by the user, but only per-app and per-device.
     * 4. [SkyStatus.LocationDisabled] — permission granted, system switch off:
     *    a settings trip, not an app problem.
     * 5. [SkyStatus.WaitingForFix] — nothing is wrong, just wait.
     * 6. feed trouble ([SkyStatus.Offline] / [SkyStatus.RateLimited] /
     *    [SkyStatus.ProviderError]) — the app is working and the data is not.
     *    Kept above the two normal states because a user staring at an empty sky
     *    deserves to know it is empty because nothing is arriving. Note that
     *    bubbles may still be drawn underneath it during the staleness grace
     *    period: the last known positions are still the best guess available.
     * 7. [SkyStatus.NothingInView] — everything works, nothing is up there.
     * 8. [SkyStatus.Tracking] — everything works and something is.
     */
    private fun frame(
        location: LocationReading,
        orientation: OrientationReading?,
        feed: FeedState,
        pin: IcaoHex?,
        range: ViewRange,
        fov: CameraProjection.FieldOfView?,
    ): SkyState {
        val accuracy = (orientation as? OrientationReading.Available)?.orientation?.accuracy
            ?: OrientationAccuracy.UNRELIABLE
        // One instant for the whole frame: staleness and dead reckoning must not
        // disagree about what "now" is.
        val now = clock()
        val fresh = feed.freshSuccess(now)
        val attribution = fresh?.let(::attributionOf)

        // Where the camera points, independent of whether we know where on Earth
        // we are: the UI needs it to turn an absolute bearing into "turn left".
        // Null when the phone is aimed at the zenith, where the horizontal
        // component vanishes and the azimuth is both meaningless and violently
        // unstable — exactly the attitude this app is held in.
        val pointing = (orientation as? OrientationReading.Available)?.orientation?.let {
            val axis = cameraAxis(it.rotationMatrix)
            if (hypot(axis.x, axis.y) < ZENITH_EPSILON) {
                null
            } else {
                Geodesy.normalizeDegrees(atan2(axis.x, axis.y) * RAD_TO_DEG)
            }
        }

        // How far above the horizon the camera looks. Unlike the azimuth this is
        // well defined all the way to the zenith, so it is never withheld.
        val pointingElevation = (orientation as? OrientationReading.Available)?.orientation?.let {
            val axis = cameraAxis(it.rotationMatrix)
            atan2(axis.z, hypot(axis.x, axis.y)) * RAD_TO_DEG
        }
        val here = (location as? LocationReading.Available)?.fix

        fun state(
            status: SkyStatus,
            inCone: List<ProjectedCandidate> = emptyList(),
            nearby: List<Candidate> = emptyList(),
            pinned: IcaoHex? = pin,
        ) = SkyState(
            status = status,
            inCone = inCone,
            nearby = nearby,
            pinned = pinned,
            orientationAccuracy = accuracy,
            attribution = attribution,
            pointingAzimuthDegrees = pointing,
            range = range,
            pointingElevationDegrees = pointingElevation,
            observerFix = here,
        )

        if (fov == null) return state(SkyStatus.NeedsCameraPermission)
        if (location is LocationReading.PermissionDenied) return state(SkyStatus.NeedsLocationPermission)
        if (orientation is OrientationReading.Blocked) return state(SkyStatus.SensorsBlocked)
        if (orientation is OrientationReading.Unavailable) return state(SkyStatus.SensorsBlocked)
        if (location is LocationReading.ProviderDisabled) return state(SkyStatus.LocationDisabled)
        if (location !is LocationReading.Available) return state(SkyStatus.WaitingForFix)

        val device = (orientation as? OrientationReading.Available)?.orientation
        val observer = observer(location.fix, device, accuracy)
        val visible = if (fresh == null) {
            emptyList()
        } else {
            // The whole sky, sorted by how far off-axis each aircraft is, so one
            // pass produces both what is in the cone and what is merely nearby.
            // Visibility.MAX_TRACKED therefore caps the two lists together, and
            // because the list is sorted it is the aircraft nearest the centre of
            // the screen that survive the cap.
            Visibility.candidates(fresh.traffic, observer, feed.secondsSince(now), WHOLE_SKY_DEGREES, range)
        }

        val pinned = when {
            pin == null -> null
            // A feed hiccup is not the aircraft disappearing, and nothing is
            // drawn while the data is stale, so there is no bubble to strand.
            fresh == null -> pin
            visible.any { it.traffic.aircraft.hex == pin } -> pin
            else -> {
                pinnedHex.value = null
                null
            }
        }

        val inCone = ArrayList<ProjectedCandidate>(visible.size)
        val nearby = ArrayList<Candidate>(visible.size)
        for (candidate in visible) {
            val wanted = candidate.separationDegrees <= CONE_HALF_ANGLE_DEGREES ||
                candidate.traffic.aircraft.hex == pinned
            val point = if (wanted && device != null) project(candidate, device.rotationMatrix, fov) else null
            if (point == null) {
                nearby += candidate
            } else {
                inCone += ProjectedCandidate(
                    candidate = candidate,
                    x = point.x,
                    y = point.y,
                    inFrame = point.inFrame,
                    screenHeadingDegrees = device?.let { screenHeading(candidate, it.rotationMatrix, fov) },
                    shape = AircraftShape.of(candidate.traffic.aircraft),
                )
            }
        }

        feedStatus(feed.lastResult)?.let { return state(it, inCone, nearby, pinned) }
        if (inCone.isEmpty()) {
            val nearest = nearby.firstOrNull()?.sky?.azimuthDegrees
            return state(SkyStatus.NothingInView(nearby.size, nearest), inCone, nearby, pinned)
        }
        return state(SkyStatus.Tracking, inCone, nearby, pinned)
    }

    /**
     * Which way [candidate] is flying across the preview, or null when that
     * cannot honestly be drawn.
     *
     * The feed reports a missing track as 0, due north, which is also a real
     * track; the UI already treats exactly 0 as absent, and so does this. An
     * aircraft barely moving over the ground — a hovering helicopter — has a
     * track that is noise. Either way no nose is drawn, rather than one pointing
     * north by accident.
     */
    private fun screenHeading(
        candidate: Candidate,
        rotation: Mat3,
        fov: CameraProjection.FieldOfView,
    ): Double? {
        val fix = candidate.traffic.fix
        if (fix.trackDegrees == 0.0 || fix.groundSpeedMps < MIN_HEADING_SPEED_MPS) return null
        val horizontal = SkyGeometry.directionVector(fix.trackDegrees, 0.0) * fix.groundSpeedMps
        val velocity = horizontal + Vec3.UP * (fix.verticalRateMps ?: 0.0)
        val position = SkyGeometry.directionVector(candidate.sky.azimuthDegrees, candidate.sky.elevationDegrees) *
            candidate.sky.slantRangeMeters
        return CameraProjection.screenHeadingDegrees(position, velocity, rotation, fov)
    }

    /**
     * Where on the preview [candidate] belongs, or null when it is behind the
     * lens — which only happens for a pinned aircraft the user has turned away
     * from, since the cone itself is narrow.
     */
    private fun project(
        candidate: Candidate,
        rotation: Mat3,
        fov: CameraProjection.FieldOfView,
    ): CameraProjection.ScreenPoint? = CameraProjection.project(
        targetEnu = SkyGeometry.directionVector(candidate.sky.azimuthDegrees, candidate.sky.elevationDegrees),
        deviceRotation = rotation,
        fov = fov,
    )

    /**
     * The observer, pointing where the rear camera points.
     *
     * With no orientation reading yet the phone is treated as pointing straight
     * up, which puts nothing in the cone (the caller skips projection entirely)
     * but still orders [SkyState.nearby] by something sensible — distance from
     * the zenith.
     */
    private fun observer(
        fix: ObserverFix,
        device: DeviceOrientation?,
        accuracy: OrientationAccuracy,
    ): Observer {
        val axis = device?.let { cameraAxis(it.rotationMatrix) } ?: Vec3.UP
        return Observer(
            latitude = fix.latitude,
            longitude = fix.longitude,
            altitudeMeters = fix.altitudeMeters,
            azimuthDegrees = Geodesy.normalizeDegrees(atan2(axis.x, axis.y) * RAD_TO_DEG),
            elevationDegrees = atan2(axis.z, hypot(axis.x, axis.y)) * RAD_TO_DEG,
            accuracy = accuracy,
        )
    }

    private fun movedFar(from: ObserverFix, to: ObserverFix): Boolean =
        Geodesy.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude) > REPOLL_DISTANCE_METERS

    /** The last poll's outcome, or null when the feed has nothing to complain about. */
    private fun feedStatus(result: TrafficResult?): SkyStatus? = when (result) {
        null, is TrafficResult.Success -> null
        is TrafficResult.NoNetwork -> SkyStatus.Offline
        is TrafficResult.RateLimited -> SkyStatus.RateLimited
        is TrafficResult.ProviderError -> SkyStatus.ProviderError("${result.provider}: ${result.detail}")
    }

    /**
     * Split the feed's ready-made credit line into something a UI can render as
     * a link. adsb.fi's terms require the credit, so an unparseable line is kept
     * whole as the label rather than dropped.
     */
    private fun attributionOf(success: TrafficResult.Success): Attribution {
        val text = success.attribution.trim()
        val url = LINK.find(text)?.value?.trimEnd('.', ',') ?: return Attribution(text, "")
        val name = text.replace(url, "").trim().trimEnd('—', '-', ':', ',').trim()
        return Attribution(name.ifEmpty { success.provider }, url)
    }

    /**
     * The last thing the feed said, and the last thing it said that was useful.
     *
     * The two are kept apart so that a failed poll can put a warning on screen
     * without throwing away aircraft that are still worth dead-reckoning.
     */
    private data class FeedState(
        val lastResult: TrafficResult? = null,
        val success: TrafficResult.Success? = null,
        val successAtMillis: Long = 0L,
    ) {
        fun freshSuccess(nowMillis: Long): TrafficResult.Success? =
            success?.takeIf { nowMillis - successAtMillis < STALE_AFTER.inWholeMilliseconds }

        /** Seconds to dead-reckon by, on top of each fix's own age. */
        fun secondsSince(nowMillis: Long): Double =
            if (success == null) 0.0 else (nowMillis - successAtMillis) / 1000.0
    }

    companion object {
        /**
         * How often to ask the feed. Fast enough that an aircraft's dead-reckoned
         * position never drifts far, slow enough to be a polite guest on a free
         * service that also serves everyone else.
         */
        val POLL_INTERVAL: Duration = 4.seconds

        /**
         * How long the last good answer keeps being drawn once the feed stops
         * answering.
         *
         * An airliner in the cruise does about 250 m/s. Fifteen seconds of dead
         * reckoning is therefore ~3.7 km of *assumed* straight flight; if it is
         * genuinely straight and level, the prediction is good to a few hundred
         * metres, which at 15 km slant range is around one degree — inside the
         * compass's own error, so the bubble is still on the right aeroplane. If
         * it turned instead, the error grows as the square of the time and by
         * fifteen seconds a 2°/s turn has put it ~1 km off track: about four
         * degrees, a third of the cone, and visibly wrong.
         *
         * That is the honest limit, so past it the app stops claiming to know
         * where anything is. It also happens to be three or four missed polls,
         * which is long enough to ride out a single lost packet or a walk past a
         * lift shaft without the screen flickering empty.
         */
        val STALE_AFTER: Duration = 15.seconds

        /**
         * How wide the pointing cone is, as a half-angle. A little wider than a
         * phone camera's vertical half-FOV, so an aircraft the user can see at
         * the very edge of the preview is still a candidate.
         */
        const val CONE_HALF_ANGLE_DEGREES: Double = 12.0

        /**
         * Re-poll early after moving this far.
         *
         * Every [ViewRange] asks the feed about a circle roughly 6 km wider than
         * the furthest it shows (46 km for 40 km by default), so there is about
         * that much slack around what the user can see. Move further than 5 km
         * from where the last question was asked and that slack is gone —
         * something visible may never have been in the answer.
         */
        const val REPOLL_DISTANCE_METERS: Double = 5_000.0

        /** Slower than this over the ground, a track is noise: about 20 km/h. */
        const val MIN_HEADING_SPEED_MPS: Double = 5.0

        /** How long to wait before asking the camera again for its field of view. */
        val FOV_RETRY_INTERVAL: Duration = 1.seconds

        /** Every direction, so one call to [Visibility.candidates] sorts the lot. */
        private const val WHOLE_SKY_DEGREES: Double = 180.0

        private const val RAD_TO_DEG: Double = 180.0 / Math.PI

        /** Below this horizontal component the camera is effectively at the zenith. */
        private const val ZENITH_EPSILON: Double = 1e-3

        private val LINK = Regex("https?://\\S+")

        /** The direction the rear camera looks: device -z, in world coordinates. */
        private fun cameraAxis(rotation: Mat3): Vec3 = rotation.column(2) * -1.0
    }
}
