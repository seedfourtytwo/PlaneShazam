package systems.montara.flightpointer.engine

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import systems.montara.flightpointer.geo.CameraProjection
import systems.montara.flightpointer.geo.Geodesy
import systems.montara.flightpointer.geo.Mat3
import systems.montara.flightpointer.geo.SkyGeometry
import systems.montara.flightpointer.geo.Vec3
import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Observer
import systems.montara.flightpointer.model.OrientationAccuracy
import systems.montara.flightpointer.model.Route
import systems.montara.flightpointer.model.SkyPosition
import systems.montara.flightpointer.model.Traffic
import systems.montara.flightpointer.net.RouteResult
import systems.montara.flightpointer.net.RouteSource
import systems.montara.flightpointer.net.TrafficResult
import systems.montara.flightpointer.net.TrafficSource

/**
 * Stand-ins for the phone. Between them they let the whole engine run on the
 * JVM under virtual time: nothing here blocks, sleeps or talks to a network.
 */

class FakeLocationProvider(initial: LocationReading = LocationReading.WaitingForFix) : LocationProvider {
    val current = MutableStateFlow(initial)

    override fun readings(): Flow<LocationReading> = current
}

/**
 * Orientation arrives as a hot, *unconflated* flow: the same reading delivered
 * twice really is two frames, which is what makes "project every frame, not
 * every poll" observable in a test.
 */
class FakeOrientationProvider : OrientationProvider {
    private val emissions = MutableSharedFlow<OrientationReading>(replay = 1, extraBufferCapacity = 32)

    override fun readings(): Flow<OrientationReading> = emissions

    suspend fun emit(reading: OrientationReading) = emissions.emit(reading)
}

class FakeTrafficSource(private val clock: () -> Long = { 0L }) : TrafficSource {
    data class Query(
        val latitude: Double,
        val longitude: Double,
        val radiusMeters: Double,
        val atMillis: Long,
    )

    val queries = mutableListOf<Query>()

    var result: TrafficResult = feedSuccess(emptyList())

    override suspend fun trafficNear(latitude: Double, longitude: Double, radiusMeters: Double): TrafficResult {
        queries += Query(latitude, longitude, radiusMeters, clock())
        return result
    }
}

/** Answers from a table; a callsign missing from it is [RouteResult.NotFound]. */
class FakeRouteSource : RouteSource {
    val answers = mutableMapOf<String, RouteResult>()
    val lookups = mutableListOf<String>()

    override suspend fun routeFor(callsign: Callsign): RouteResult {
        lookups += callsign.value
        return answers[callsign.value] ?: RouteResult.NotFound
    }
}

val HEATHROW_TO_JFK: Route = Route(
    airline = "British Airways",
    originIata = "LHR",
    destinationIata = "JFK",
)

fun routeFound(route: Route = HEATHROW_TO_JFK): RouteResult.Found =
    RouteResult.Found(route, "Route data by adsbdb.com — https://www.adsbdb.com")

class FakeFieldOfViewProvider(
    var fov: CameraProjection.FieldOfView? = PREVIEW_FOV,
) : FieldOfViewProvider {
    var calls: Int = 0

    override suspend fun previewFieldOfView(): CameraProjection.FieldOfView? {
        calls++
        return fov
    }
}

/** Roughly a Pixel's main camera once the preview crop is taken into account. */
val PREVIEW_FOV: CameraProjection.FieldOfView = CameraProjection.FieldOfView(66.0, 50.0)

const val OBSERVER_LATITUDE: Double = 51.5
const val OBSERVER_LONGITUDE: Double = -0.12

val OBSERVER_FIX: ObserverFix = ObserverFix(
    latitude = OBSERVER_LATITUDE,
    longitude = OBSERVER_LONGITUDE,
    altitudeMeters = 20.0,
    horizontalAccuracyMeters = 8.0,
    ageMillis = 0L,
)

fun feedSuccess(
    traffic: List<Traffic>,
    provider: String = "adsb.fi",
    attribution: String = "Data by adsb.fi — https://adsb.fi",
): TrafficResult.Success = TrafficResult.Success(traffic, provider, attribution)

/**
 * Traffic [groundKm] away from the observer on the given [bearingDegrees], at
 * [altitudeMeters]. Standing still by default, so that a test which does not
 * care about dead reckoning gets a bubble that stays put.
 *
 * An A320 unless told otherwise: the visibility rule is an angular size rule, so
 * a fake with no type code would be sized by a deliberately pessimistic default
 * and engine tests about status and pinning would start depending on it.
 */
fun trafficAt(
    hex: String,
    bearingDegrees: Double,
    groundKm: Double,
    altitudeMeters: Double = 10_000.0,
    groundSpeedMps: Double = 0.0,
    trackDegrees: Double = 90.0,
    ageSeconds: Double = 0.0,
    callsign: String? = "TST123",
    typeCode: String? = "A320",
): Traffic {
    val at = Geodesy.advance(
        lat = OBSERVER_LATITUDE,
        lon = OBSERVER_LONGITUDE,
        trackDegrees = bearingDegrees,
        groundSpeedMps = groundKm * 1000.0,
        seconds = 1.0,
    )
    return Traffic(
        aircraft = Aircraft(hex = IcaoHex(hex), typeCode = typeCode),
        callsign = callsign?.let(::Callsign),
        fix = Fix(
            latitude = at.latitude,
            longitude = at.longitude,
            altitudeMeters = altitudeMeters,
            groundSpeedMps = groundSpeedMps,
            trackDegrees = trackDegrees,
            ageSeconds = ageSeconds,
        ),
    )
}

/** Where [traffic] sits in the observer's sky before any dead reckoning. */
fun skyOf(traffic: Traffic): SkyPosition = SkyGeometry.skyPosition(
    observer = Observer(
        latitude = OBSERVER_FIX.latitude,
        longitude = OBSERVER_FIX.longitude,
        altitudeMeters = OBSERVER_FIX.altitudeMeters,
        azimuthDegrees = 0.0,
        elevationDegrees = 0.0,
        accuracy = OrientationAccuracy.HIGH,
    ),
    fix = traffic.fix,
)

/**
 * A rotation-vector reading for a phone whose rear camera points at the given
 * azimuth and elevation, held with no roll.
 *
 * The matrix is the device-to-world one Android hands over: its columns are the
 * device axes in ENU, and the camera looks along device -z.
 */
fun pointingAt(
    azimuthDegrees: Double,
    elevationDegrees: Double,
    accuracy: OrientationAccuracy = OrientationAccuracy.HIGH,
): OrientationReading.Available {
    val forward = SkyGeometry.directionVector(azimuthDegrees, elevationDegrees)
    val right = (forward cross Vec3.UP).normalized()
    val up = (right cross forward).normalized()
    val back = forward * -1.0
    return OrientationReading.Available(
        DeviceOrientation(
            rotationMatrix = Mat3(
                right.x, up.x, back.x,
                right.y, up.y, back.y,
                right.z, up.z, back.z,
            ),
            accuracy = accuracy,
        ),
    )
}

/** Pointed straight at [traffic] as it was when its fix was taken. */
fun pointingAtTraffic(traffic: Traffic): OrientationReading.Available {
    val sky = skyOf(traffic)
    return pointingAt(sky.azimuthDegrees, sky.elevationDegrees)
}
