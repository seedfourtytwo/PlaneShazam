package systems.montara.flightpointer.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import systems.montara.flightpointer.geo.CameraProjection
import systems.montara.flightpointer.geo.Geodesy
import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.geo.SkyGeometry
import systems.montara.flightpointer.geo.Vec3
import systems.montara.flightpointer.geo.Visibility
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Candidate
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Units
import systems.montara.flightpointer.net.RouteResult
import systems.montara.flightpointer.net.RouteSource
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
 */
class SkyEngine(
    private val locationProvider: LocationProvider,
    private val orientationProvider: OrientationProvider,
    private val trafficSource: TrafficSource,
    private val fieldOfViewProvider: FieldOfViewProvider,
    private val routeSource: RouteSource,
    scope: CoroutineScope,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private val pinnedHex = MutableStateFlow<IcaoHex?>(null)

    /** The camera's digital zoom, as applied — 1 is the lens's own view. */
    private val zoomRatio = MutableStateFlow(1.0)

    /**
     * The pinned aircraft's route, keyed by its Callsign, and nothing else: it
     * leaves the screen when the pin does. Repeat lookups are the source's to
     * answer from its own cache, which knows when an answer has gone stale.
     */
    private val routes = MutableStateFlow<Map<Callsign, RouteResult.Found>>(emptyMap())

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

    /**
     * The zoom the camera has actually applied, which narrows the field of view
     * every bubble is projected into. Report the applied ratio rather than the
     * one asked for: they differ for a frame or two, and in between the bubbles
     * would sit on the wrong aircraft.
     *
     * Anything that cannot be a crop is ignored rather than trusted.
     */
    fun setZoom(ratio: Double) {
        if (ratio > 0.0 && ratio.isFinite()) zoomRatio.value = ratio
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
     * One flow with everything in it, so that a single subscription starts the
     * location collector, the poll loop and the per-frame projection — and
     * cancelling it stops all three.
     */
    private fun states(): Flow<SkyState> = channelFlow {
        val location = MutableStateFlow<LocationReading>(LocationReading.WaitingForFix)
        val feed = MutableStateFlow(FeedState())

        launch { locationProvider.readings().collect { location.value = it } }
        launch { pollTraffic(location, feed) }
        launch { lookUpPinnedRoute(feed) }

        combine(
            location,
            orientations(),
            feed,
            combine(pinnedHex, routes, ::Pair),
            combine(fieldsOfView(), zoomRatio) { fov, zoom -> fov?.zoomedBy(zoom) },
        ) { fix, orientation, traffic, (pin, found), fov ->
            frame(fix, orientation, traffic, pin, found, fov)
        }.collect { send(it) }
    }

    /**
     * Look up where the pinned aircraft is flying from and to.
     *
     * Only the pinned one: pinning is the user asking "what is that", and a
     * lookup per aircraft per poll would hammer a free service for answers
     * nobody reads. A failed lookup is retried while the pin holds; an unknown
     * route is not, because the answer will not change within the flight.
     */
    private suspend fun lookUpPinnedRoute(feed: StateFlow<FeedState>) {
        combine(pinnedHex, feed) { pin, state ->
            pin?.let { hex -> state.success?.traffic?.firstOrNull { it.aircraft.hex == hex }?.callsign }
        }.distinctUntilChanged().collectLatest { callsign ->
            routes.value = emptyMap()
            if (callsign == null) return@collectLatest
            while (true) {
                when (val result = routeSource.routeFor(callsign)) {
                    is RouteResult.Found -> {
                        routes.value = mapOf(callsign to result)
                        return@collectLatest
                    }
                    RouteResult.NotFound -> return@collectLatest
                    is RouteResult.Failed -> delay(ROUTE_RETRY_INTERVAL)
                }
            }
        }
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

            val result = trafficSource.trafficNear(from.latitude, from.longitude, QUERY_RADIUS_METERS)
            val at = clock()
            feed.value = when (result) {
                is TrafficResult.Success -> FeedState(result, result, at)
                else -> feed.value.copy(lastResult = result)
            }

            // Wake early if the observer has moved far enough that the circle we
            // asked about no longer covers the sky they can see.
            withTimeoutOrNull(POLL_INTERVAL) {
                location.first { it is LocationReading.Available && movedFar(from, it.fix) }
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
        found: Map<Callsign, RouteResult.Found>,
        fov: CameraProjection.FieldOfView?,
    ): SkyState {
        val accuracy = (orientation as? OrientationReading.Available)?.orientation?.accuracy
            ?: OrientationAccuracy.UNRELIABLE
        // One instant for the whole frame: staleness and dead reckoning must not
        // disagree about what "now" is.
        val now = clock()
        val fresh = feed.freshSuccess(now)
        val attribution = fresh?.let { attributionOf(it.attribution, fallbackName = it.provider) }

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
            positionsAgeMillis = fresh?.let { now - feed.successAtMillis },
            // Credited only while a route it supplied is on screen.
            routeAttribution = inCone.firstNotNullOfOrNull { projected ->
                projected.candidate.traffic.callsign?.let(found::get)
            }?.let { attributionOf(it.attribution, fallbackName = ROUTE_PROVIDER) },
            pointingAzimuthDegrees = pointing,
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
            val seconds = feed.secondsSince(now)
            val sorted = Visibility.candidates(fresh.traffic, observer, seconds, WHOLE_SKY_DEGREES)
            // The cap keeps what is nearest where the phone points, which in a
            // busy sky can squeeze out the pinned aircraft once the user turns
            // away from it. Being cut is not the aircraft disappearing.
            if (pin == null || sorted.any { it.traffic.aircraft.hex == pin }) {
                sorted
            } else {
                sorted + Visibility.candidates(
                    fresh.traffic.filter { it.aircraft.hex == pin },
                    observer,
                    seconds,
                    WHOLE_SKY_DEGREES,
                )
            }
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
                    route = candidate.traffic.callsign?.let(found::get)?.route,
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
     * Split a source's ready-made credit line into something a UI can render as
     * a link. The credit is a condition of using the data, so an unparseable line
     * is kept whole as the label rather than dropped.
     */
    private fun attributionOf(credit: String, fallbackName: String): Attribution {
        val text = credit.trim()
        val url = LINK.find(text)?.value?.trimEnd('.', ',') ?: return Attribution(text, "")
        val name = text.replace(url, "").trim().trimEnd('—', '-', ':', ',').trim()
        return Attribution(name.ifEmpty { fallbackName }, url)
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
         * [Visibility.QUERY_RADIUS_NM] is about 46 km and aircraft stop being
         * worth showing beyond 40 km, so the queried circle has roughly 6 km of
         * slack around what the user can see. Move further than 5 km from where
         * the last question was asked and that slack is gone — something visible
         * may never have been in the answer.
         */
        const val REPOLL_DISTANCE_METERS: Double = 5_000.0

        /** How long to wait before asking again for a route whose lookup failed. */
        val ROUTE_RETRY_INTERVAL: Duration = 30.seconds

        /** How long to wait before asking the camera again for its field of view. */
        val FOV_RETRY_INTERVAL: Duration = 1.seconds

        val QUERY_RADIUS_METERS: Double = Units.nauticalMilesToMeters(Visibility.QUERY_RADIUS_NM)

        /** Every direction, so one call to [Visibility.candidates] sorts the lot. */
        private const val WHOLE_SKY_DEGREES: Double = 180.0

        private const val RAD_TO_DEG: Double = 180.0 / Math.PI

        /** Below this horizontal component the camera is effectively at the zenith. */
        private const val ZENITH_EPSILON: Double = 1e-3

        private const val ROUTE_PROVIDER: String = "adsbdb"

        private val LINK = Regex("https?://\\S+")

        /** The direction the rear camera looks: device -z, in world coordinates. */
        private fun cameraAxis(rotation: Mat3): Vec3 = rotation.column(2) * -1.0
    }
}
