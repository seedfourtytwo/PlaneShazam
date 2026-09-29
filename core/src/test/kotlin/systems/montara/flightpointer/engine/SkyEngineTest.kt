package systems.montara.flightpointer.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import systems.montara.flightpointer.geo.CameraProjection
import systems.montara.flightpointer.geo.Visibility
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Units
import systems.montara.flightpointer.net.RouteResult
import systems.montara.flightpointer.net.TrafficResult
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Virtual time throughout, so the four-second poll loop costs the test suite nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
class SkyEngineTest {

    // --- no fix ------------------------------------------------------------

    @Test
    fun `waits for a fix and does not poll the feed`(): Unit = runTest {
        val rig = rig(location = LocationReading.WaitingForFix)
        frame(rig)
        advanceTimeBy(20.seconds)
        runCurrent()

        assertEquals(SkyStatus.WaitingForFix, rig.state.status)
        assertTrue(rig.state.inCone.isEmpty())
        assertTrue(rig.state.nearby.isEmpty())
        assertTrue(rig.traffic.queries.isEmpty(), "polled the feed with no fix")
    }

    // --- the happy path ----------------------------------------------------

    @Test
    fun `a fix and traffic overhead produce a centred bubble`(): Unit = runTest {
        val plane = trafficAt("a1b2c3", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        frame(rig, pointingAtTraffic(plane))

        val state = rig.state
        assertEquals(SkyStatus.Tracking, state.status)
        assertEquals(1, state.inCone.size)
        assertEquals(IcaoHex("a1b2c3"), state.inCone[0].candidate.traffic.aircraft.hex)
        assertEquals(0.5, state.inCone[0].x, 1e-9)
        assertEquals(0.5, state.inCone[0].y, 1e-9)
        assertTrue(state.inCone[0].inFrame)
        assertTrue(state.nearby.isEmpty())
        assertEquals(OrientationAccuracy.HIGH, state.orientationAccuracy)
    }

    @Test
    fun `zooming in pushes an off-centre bubble outwards by the zoom ratio`(): Unit = runTest {
        val plane = trafficAt("a1b2c4", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        val sky = skyOf(plane)
        val aside = pointingAt(sky.azimuthDegrees - 5.0, sky.elevationDegrees)
        frame(rig, aside)
        val before = rig.state.inCone.single().x - 0.5

        rig.engine.setZoom(2.0)
        frame(rig, aside)

        // A digital zoom is a centre crop: offsets on the image plane scale exactly.
        assertEquals(2.0 * before, rig.state.inCone.single().x - 0.5, 1e-9)
    }

    @Test
    fun `a zoom ratio that cannot be a crop is ignored`(): Unit = runTest {
        val plane = trafficAt("a1b2c5", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        val sky = skyOf(plane)
        val aside = pointingAt(sky.azimuthDegrees - 5.0, sky.elevationDegrees)
        frame(rig, aside)
        val before = rig.state.inCone.single().x

        rig.engine.setZoom(0.0)
        rig.engine.setZoom(Double.NaN)
        frame(rig, aside)

        assertEquals(before, rig.state.inCone.single().x, 1e-12)
    }

    @Test
    fun `inCone is sorted nearest the centre first`(): Unit = runTest {
        // Same bearing, three altitudes: elevations of about 45, 40 and 35 degrees.
        val centre = trafficAt("aa0045", bearingDegrees = 0.0, groundKm = 10.0, altitudeMeters = 10_000.0)
        val middle = trafficAt("aa0040", bearingDegrees = 0.0, groundKm = 10.0, altitudeMeters = 8_391.0)
        val edge = trafficAt("aa0035", bearingDegrees = 0.0, groundKm = 10.0, altitudeMeters = 7_002.0)
        val rig = rig(result = feedSuccess(listOf(edge, centre, middle)))
        frame(rig, pointingAtTraffic(centre))

        assertEquals(
            listOf(IcaoHex("aa0045"), IcaoHex("aa0040"), IcaoHex("aa0035")),
            rig.state.inCone.map { it.candidate.traffic.aircraft.hex },
        )
        val separations = rig.state.inCone.map { it.candidate.separationDegrees }
        assertEquals(separations.sorted(), separations)
    }

    @Test
    fun `more candidates than the cap are trimmed`(): Unit = runTest {
        val flock = (0 until 30).map { index ->
            trafficAt("b0${index.toString().padStart(4, '0')}", 0.0, 10.0, altitudeMeters = 9_000.0 + index * 34.0)
        }
        val rig = rig(result = feedSuccess(flock))
        frame(rig, pointingAt(0.0, 43.5))

        assertEquals(Visibility.MAX_TRACKED, rig.state.inCone.size)
        assertTrue(rig.state.nearby.isEmpty())
    }

    @Test
    fun `a pinned aircraft outside the cap keeps its pin`(): Unit = runTest {
        // A busy sky: the cap keeps the aircraft nearest where the phone points,
        // and the pinned one is behind the user. Turning away from it must not
        // silently drop the pin.
        val flock = (0 until 30).map { index ->
            trafficAt("b1${index.toString().padStart(4, '0')}", 0.0, 10.0, altitudeMeters = 9_000.0 + index * 34.0)
        }
        val behind = trafficAt("b1ffff", bearingDegrees = 180.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(flock + behind))
        rig.engine.pin(IcaoHex("b1ffff"))
        frame(rig, pointingAt(0.0, 43.5))

        assertEquals(IcaoHex("b1ffff"), rig.state.pinned)
        assertTrue(
            rig.state.nearby.any { it.traffic.aircraft.hex == IcaoHex("b1ffff") } ||
                rig.state.inCone.any { it.candidate.traffic.aircraft.hex == IcaoHex("b1ffff") },
            "the pinned aircraft fell off the lists",
        )
    }

    // --- projection happens per frame, not per poll -------------------------

    @Test
    fun `dead reckoning moves the bubble between polls`(): Unit = runTest {
        val plane = trafficAt("c0ffee", bearingDegrees = 0.0, groundKm = 10.0, groundSpeedMps = 250.0, trackDegrees = 90.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        val pointing = pointingAtTraffic(plane)

        frame(rig, pointing)
        val atFix = rig.state.inCone.single().x
        assertEquals(0.5, atFix, 1e-9)

        // Three seconds later the feed has said nothing new, but the aircraft has
        // flown 750 m east, so the bubble must have moved.
        advanceTimeBy(3.seconds)
        frame(rig, pointing)
        val later = rig.state.inCone.single().x

        assertTrue(abs(later - atFix) > 0.01, "bubble did not move: $atFix then $later")
        assertTrue(rig.traffic.queries.size == 1, "a poll snuck in and made this test meaningless")
    }

    // --- nearby ------------------------------------------------------------

    @Test
    fun `an aircraft outside the cone is nearby with a bearing to it`(): Unit = runTest {
        val plane = trafficAt("d00d11", bearingDegrees = 90.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        frame(rig, pointingAt(0.0, 45.0))

        val status = assertIs<SkyStatus.NothingInView>(rig.state.status)
        assertEquals(1, status.nearbyCount)
        assertEquals(90.0, assertNotNull(status.nearestBearingDegrees), 0.5)
        assertTrue(rig.state.inCone.isEmpty())
        assertEquals(1, rig.state.nearby.size)
    }

    @Test
    fun `an empty feed reports nothing in view`(): Unit = runTest {
        val rig = rig(result = feedSuccess(emptyList()))
        frame(rig)

        assertEquals(SkyStatus.NothingInView(0, null), rig.state.status)
    }

    // --- status precedence -------------------------------------------------

    @Test
    fun `blocked sensors report SensorsBlocked`(): Unit = runTest {
        val rig = rig()
        frame(rig, OrientationReading.Blocked)

        assertEquals(SkyStatus.SensorsBlocked, rig.state.status)
        assertEquals(OrientationAccuracy.UNRELIABLE, rig.state.orientationAccuracy)
    }

    @Test
    fun `a missing rotation sensor reports SensorsBlocked`(): Unit = runTest {
        val rig = rig()
        frame(rig, OrientationReading.Unavailable)

        assertEquals(SkyStatus.SensorsBlocked, rig.state.status)
    }

    @Test
    fun `no preview field of view reports NeedsCameraPermission`(): Unit = runTest {
        val rig = rig(fov = null)
        frame(rig)

        assertEquals(SkyStatus.NeedsCameraPermission, rig.state.status)
    }

    @Test
    fun `denied location permission reports NeedsLocationPermission and does not poll`(): Unit = runTest {
        val rig = rig(location = LocationReading.PermissionDenied)
        frame(rig)
        advanceTimeBy(20.seconds)
        runCurrent()

        assertEquals(SkyStatus.NeedsLocationPermission, rig.state.status)
        assertTrue(rig.traffic.queries.isEmpty())
    }

    @Test
    fun `location switched off reports LocationDisabled`(): Unit = runTest {
        val rig = rig(location = LocationReading.ProviderDisabled)
        frame(rig)

        assertEquals(SkyStatus.LocationDisabled, rig.state.status)
    }

    @Test
    fun `a rate limited feed reports RateLimited`(): Unit = runTest {
        val rig = rig(result = TrafficResult.RateLimited("adsb.fi"))
        frame(rig)

        assertEquals(SkyStatus.RateLimited, rig.state.status)
    }

    @Test
    fun `an unreachable feed reports Offline`(): Unit = runTest {
        val rig = rig(result = TrafficResult.NoNetwork("dns is dead"))
        frame(rig)

        assertEquals(SkyStatus.Offline, rig.state.status)
    }

    @Test
    fun `a broken feed reports ProviderError with the detail`(): Unit = runTest {
        val rig = rig(result = TrafficResult.ProviderError("adsb.fi", "HTTP 503"))
        frame(rig)

        val status = assertIs<SkyStatus.ProviderError>(rig.state.status)
        assertEquals("adsb.fi: HTTP 503", status.detail)
    }

    /**
     * The order is the contract: exactly one status wins, and the winner is the
     * thing the user has to fix first. Each stage below removes one problem and
     * asserts that the next one down is now on screen.
     */
    @Test
    fun `status precedence runs camera then location then sensors then fix then feed`(): Unit = runTest {
        val plane = trafficAt("e11e11", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(location = LocationReading.PermissionDenied, result = feedSuccess(listOf(plane)), fov = null)

        // No preview at all: nothing else can be drawn, so it goes first.
        frame(rig, OrientationReading.Blocked)
        assertEquals(SkyStatus.NeedsCameraPermission, rig.state.status)

        // Camera back; a denied location permission beats blocked sensors.
        rig.camera.fov = PREVIEW_FOV
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(SkyStatus.NeedsLocationPermission, rig.state.status)

        // Location permitted but switched off, sensors still blocked: sensors win.
        rig.location.current.value = LocationReading.ProviderDisabled
        runCurrent()
        assertEquals(SkyStatus.SensorsBlocked, rig.state.status)

        // Sensors back: the system toggle is next.
        frame(rig, pointingAtTraffic(plane))
        assertEquals(SkyStatus.LocationDisabled, rig.state.status)

        // Location on but no fix yet: that beats anything about the feed.
        rig.location.current.value = LocationReading.WaitingForFix
        frame(rig, pointingAtTraffic(plane))
        assertEquals(SkyStatus.WaitingForFix, rig.state.status)

        // Fix arrives, traffic arrives, and we are pointed at it.
        rig.location.current.value = LocationReading.Available(OBSERVER_FIX)
        frame(rig, pointingAtTraffic(plane))
        assertEquals(SkyStatus.Tracking, rig.state.status)

        // The feed dies. Within the grace period the bubble stays, but the user
        // is told the data is no longer arriving: feed trouble beats Tracking.
        rig.traffic.result = TrafficResult.NoNetwork("no signal")
        advanceTimeBy(4.seconds)
        frame(rig, pointingAtTraffic(plane))
        assertEquals(SkyStatus.Offline, rig.state.status)
        assertEquals(1, rig.state.inCone.size)

        // Feed healthy again and the sky is empty: pointed at nothing.
        rig.traffic.result = feedSuccess(emptyList())
        advanceTimeBy(4.seconds)
        frame(rig, pointingAtTraffic(plane))
        assertEquals(SkyStatus.NothingInView(0, null), rig.state.status)
    }

    // --- staleness ---------------------------------------------------------

    @Test
    fun `traffic inside the grace period survives a failing feed`(): Unit = runTest {
        val plane = trafficAt("f00d01", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.traffic.result = TrafficResult.NoNetwork("no signal")

        // Just inside the cutoff. Deliberately a literal, so that moving the
        // constant has to be a decision rather than an accident.
        assertEquals(15.seconds, SkyEngine.STALE_AFTER)
        advanceTimeBy(14_500.milliseconds)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(SkyStatus.Offline, rig.state.status)
        assertEquals(1, rig.state.inCone.size)
        assertNotNull(rig.state.attribution)
        assertEquals(14_500L, rig.state.positionsAgeMillis)
    }

    @Test
    fun `positions age counts from the last good poll`(): Unit = runTest {
        val plane = trafficAt("f00d03", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        advanceTimeBy(1_500.milliseconds)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(1_500L, rig.state.positionsAgeMillis)
    }

    @Test
    fun `traffic past the grace period is dropped`(): Unit = runTest {
        val plane = trafficAt("f00d02", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.traffic.result = TrafficResult.NoNetwork("no signal")

        advanceTimeBy(15_500.milliseconds)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(SkyStatus.Offline, rig.state.status)
        assertTrue(rig.state.inCone.isEmpty())
        assertTrue(rig.state.nearby.isEmpty())
        assertNull(rig.state.attribution)
        assertNull(rig.state.positionsAgeMillis)
    }

    // --- pinning -----------------------------------------------------------

    @Test
    fun `a pinned aircraft keeps its bubble after leaving the cone`(): Unit = runTest {
        val plane = trafficAt("aab001", bearingDegrees = 40.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        val pointing = pointingAt(0.0, 45.0)

        frame(rig, pointing)
        assertTrue(rig.state.inCone.isEmpty(), "28 degrees off axis should be outside the cone")

        rig.engine.pin(IcaoHex("aab001"))
        frame(rig, pointing)

        val state = rig.state
        assertEquals(IcaoHex("aab001"), state.pinned)
        assertEquals(1, state.inCone.size)
        assertTrue(state.inCone[0].candidate.separationDegrees > SkyEngine.CONE_HALF_ANGLE_DEGREES)
        assertTrue(state.nearby.isEmpty())
        assertEquals(SkyStatus.Tracking, state.status)
    }

    @Test
    fun `clearing the pin returns the aircraft to nearby`(): Unit = runTest {
        val plane = trafficAt("aab002", bearingDegrees = 40.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.engine.pin(IcaoHex("aab002"))
        frame(rig, pointingAt(0.0, 45.0))
        assertEquals(1, rig.state.inCone.size)

        rig.engine.clearPin()
        frame(rig, pointingAt(0.0, 45.0))

        assertNull(rig.state.pinned)
        assertTrue(rig.state.inCone.isEmpty())
        assertEquals(1, rig.state.nearby.size)
    }

    @Test
    fun `a pinned aircraft that vanishes from the feed leaves no stuck bubble`(): Unit = runTest {
        val plane = trafficAt("aab003", bearingDegrees = 0.0, groundKm = 10.0)
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.engine.pin(IcaoHex("aab003"))
        frame(rig, pointingAtTraffic(plane))
        assertEquals(1, rig.state.inCone.size)

        rig.traffic.result = feedSuccess(emptyList())
        advanceTimeBy(4.seconds)
        frame(rig, pointingAtTraffic(plane))

        assertNull(rig.state.pinned, "the pin outlived the aircraft")
        assertTrue(rig.state.inCone.isEmpty())
        assertEquals(SkyStatus.NothingInView(0, null), rig.state.status)
    }

    // --- routes ------------------------------------------------------------

    @Test
    fun `pinning an aircraft looks up its route and shows it`(): Unit = runTest {
        val plane = trafficAt("aab010", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW117")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.routes.answers["BAW117"] = routeFound()
        frame(rig, pointingAtTraffic(plane))
        assertNull(rig.state.inCone.single().route)

        rig.engine.pin(IcaoHex("aab010"))
        frame(rig, pointingAtTraffic(plane))

        assertEquals(HEATHROW_TO_JFK, rig.state.inCone.single().route)
        assertEquals(Attribution("Route data by adsbdb.com", "https://www.adsbdb.com"), rig.state.routeAttribution)
    }

    @Test
    fun `unpinning takes the route and its credit off screen`(): Unit = runTest {
        val plane = trafficAt("aab016", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW121")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.routes.answers["BAW121"] = routeFound()
        rig.engine.pin(IcaoHex("aab016"))
        frame(rig, pointingAtTraffic(plane))
        assertNotNull(rig.state.routeAttribution)

        rig.engine.clearPin()
        frame(rig, pointingAtTraffic(plane))

        assertNull(rig.state.inCone.single().route)
        assertNull(rig.state.routeAttribution)
    }

    @Test
    fun `pinning again asks the source again, so its expiry is honoured`(): Unit = runTest {
        val plane = trafficAt("aab017", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW122")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.routes.answers["BAW122"] = routeFound()
        rig.engine.pin(IcaoHex("aab017"))
        frame(rig, pointingAtTraffic(plane))
        rig.engine.clearPin()
        frame(rig, pointingAtTraffic(plane))
        rig.engine.pin(IcaoHex("aab017"))
        frame(rig, pointingAtTraffic(plane))

        assertEquals(listOf("BAW122", "BAW122"), rig.routes.lookups)
        assertEquals(HEATHROW_TO_JFK, rig.state.inCone.single().route)
    }

    @Test
    fun `nothing is looked up for aircraft that are merely in view`(): Unit = runTest {
        val plane = trafficAt("aab011", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW118")
        val rig = rig(result = feedSuccess(listOf(plane)))
        frame(rig, pointingAtTraffic(plane))
        advanceTimeBy(12.seconds)
        frame(rig, pointingAtTraffic(plane))

        assertTrue(rig.routes.lookups.isEmpty(), "looked up a route nobody asked for")
        assertNull(rig.state.routeAttribution)
    }

    @Test
    fun `a pinned aircraft is looked up once, not on every poll`(): Unit = runTest {
        val plane = trafficAt("aab012", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW119")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.routes.answers["BAW119"] = routeFound()
        rig.engine.pin(IcaoHex("aab012"))
        frame(rig, pointingAtTraffic(plane))
        advanceTimeBy(20.seconds)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(listOf("BAW119"), rig.routes.lookups)
    }

    @Test
    fun `an aircraft with no callsign is never looked up`(): Unit = runTest {
        val plane = trafficAt("aab013", bearingDegrees = 0.0, groundKm = 10.0, callsign = null)
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.engine.pin(IcaoHex("aab013"))
        frame(rig, pointingAtTraffic(plane))

        assertTrue(rig.routes.lookups.isEmpty())
        assertNull(rig.state.inCone.single().route)
    }

    @Test
    fun `a failed lookup is retried while the aircraft stays pinned`(): Unit = runTest {
        val plane = trafficAt("aab014", bearingDegrees = 0.0, groundKm = 10.0, callsign = "BAW120")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.routes.answers["BAW120"] = RouteResult.Failed("timeout")
        rig.engine.pin(IcaoHex("aab014"))
        frame(rig, pointingAtTraffic(plane))
        assertNull(rig.state.inCone.single().route)

        rig.routes.answers["BAW120"] = routeFound()
        advanceTimeBy(SkyEngine.ROUTE_RETRY_INTERVAL + 1.seconds)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(HEATHROW_TO_JFK, rig.state.inCone.single().route)
    }

    @Test
    fun `an unknown route is not retried`(): Unit = runTest {
        val plane = trafficAt("aab015", bearingDegrees = 0.0, groundKm = 10.0, callsign = "N123AB")
        val rig = rig(result = feedSuccess(listOf(plane)))
        rig.engine.pin(IcaoHex("aab015"))
        frame(rig, pointingAtTraffic(plane))
        advanceTimeBy(SkyEngine.ROUTE_RETRY_INTERVAL * 3)
        frame(rig, pointingAtTraffic(plane))

        assertEquals(listOf("N123AB"), rig.routes.lookups)
        assertNull(rig.state.inCone.single().route)
        assertNull(rig.state.routeAttribution)
    }

    // --- attribution -------------------------------------------------------

    @Test
    fun `attribution is carried through from the feed`(): Unit = runTest {
        val rig = rig(result = feedSuccess(emptyList()))
        frame(rig)

        assertEquals(Attribution("Data by adsb.fi", "https://adsb.fi"), rig.state.attribution)
    }

    @Test
    fun `attribution without a link keeps the credit text`(): Unit = runTest {
        val rig = rig(result = feedSuccess(emptyList(), provider = "somefeed", attribution = "Data by somefeed"))
        frame(rig)

        assertEquals(Attribution("Data by somefeed", ""), rig.state.attribution)
    }

    // --- polling -----------------------------------------------------------

    @Test
    fun `polls every four seconds with the query radius`(): Unit = runTest {
        val rig = rig()
        advanceTimeBy(9.seconds)
        runCurrent()

        assertEquals(listOf(0L, 4_000L, 8_000L), rig.traffic.queries.map { it.atMillis })
        val query = rig.traffic.queries.first()
        assertEquals(OBSERVER_LATITUDE, query.latitude, 1e-9)
        assertEquals(OBSERVER_LONGITUDE, query.longitude, 1e-9)
        assertEquals(Units.nauticalMilesToMeters(Visibility.QUERY_RADIUS_NM), query.radiusMeters, 1e-9)
    }

    @Test
    fun `moving a long way re-polls early`(): Unit = runTest {
        val rig = rig()
        assertEquals(1, rig.traffic.queries.size)

        advanceTimeBy(1.seconds)
        rig.location.current.value = LocationReading.Available(OBSERVER_FIX.copy(latitude = 52.0))
        runCurrent()

        assertEquals(2, rig.traffic.queries.size, "did not re-poll after a big move")
        assertEquals(1_000L, rig.traffic.queries[1].atMillis)
        assertEquals(52.0, rig.traffic.queries[1].latitude, 1e-9)
    }

    @Test
    fun `a small move does not re-poll early`(): Unit = runTest {
        val rig = rig()
        advanceTimeBy(1.seconds)
        rig.location.current.value = LocationReading.Available(OBSERVER_FIX.copy(latitude = OBSERVER_LATITUDE + 0.001))
        runCurrent()

        assertEquals(1, rig.traffic.queries.size)
    }

    @Test
    fun `nothing is polled while nobody is collecting`(): Unit = runTest {
        val rig = rig(watch = false)
        advanceTimeBy(30.seconds)
        runCurrent()
        assertTrue(rig.traffic.queries.isEmpty(), "polled with no collectors")
        assertEquals(0, rig.camera.calls)

        val watcher = watch(rig)
        advanceTimeBy(8.seconds)
        runCurrent()
        val whileWatched = rig.traffic.queries.size
        assertEquals(3, whileWatched)

        watcher.cancel()
        runCurrent()
        advanceTimeBy(30.seconds)
        runCurrent()

        assertEquals(whileWatched, rig.traffic.queries.size, "kept polling after the last collector left")
    }

    // --- rig ---------------------------------------------------------------

    private class Rig(
        val location: FakeLocationProvider,
        val orientation: FakeOrientationProvider,
        val traffic: FakeTrafficSource,
        val camera: FakeFieldOfViewProvider,
        val routes: FakeRouteSource,
        val engine: SkyEngine,
    ) {
        val state: SkyState get() = engine.state.value
    }

    private fun TestScope.rig(
        location: LocationReading = LocationReading.Available(OBSERVER_FIX),
        result: TrafficResult = feedSuccess(emptyList()),
        fov: CameraProjection.FieldOfView? = PREVIEW_FOV,
        watch: Boolean = true,
    ): Rig {
        val locationProvider = FakeLocationProvider(location)
        val orientationProvider = FakeOrientationProvider()
        val trafficSource = FakeTrafficSource { testScheduler.currentTime }
        trafficSource.result = result
        val camera = FakeFieldOfViewProvider(fov)
        val routes = FakeRouteSource()
        val rig = Rig(
            location = locationProvider,
            orientation = orientationProvider,
            traffic = trafficSource,
            camera = camera,
            routes = routes,
            engine = SkyEngine(
                locationProvider = locationProvider,
                orientationProvider = orientationProvider,
                trafficSource = trafficSource,
                fieldOfViewProvider = camera,
                routeSource = routes,
                scope = backgroundScope,
                clock = { testScheduler.currentTime },
            ),
        )
        if (watch) watch(rig)
        return rig
    }

    /** Start collecting the state, which is what lets the engine do any work. */
    private fun TestScope.watch(rig: Rig): Job {
        val job = backgroundScope.launch { rig.engine.state.collect {} }
        runCurrent()
        return job
    }

    /** One orientation reading, i.e. one frame. */
    private suspend fun TestScope.frame(
        rig: Rig,
        reading: OrientationReading = pointingAt(0.0, 45.0),
    ) {
        rig.orientation.emit(reading)
        runCurrent()
    }
}
