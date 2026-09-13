package systems.montara.flightpointer.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import systems.montara.flightpointer.engine.LocationProvider
import systems.montara.flightpointer.engine.LocationReading
import systems.montara.flightpointer.engine.ObserverFix

/**
 * Where the observer is, from the platform [LocationManager] and nothing else.
 *
 * `GPS_PROVIDER` is named explicitly. `FusedLocationProviderClient` and every
 * other `com.google.android.gms` API is unavailable on the target device —
 * GrapheneOS ships no Play services — and `NETWORK_PROVIDER` yields nothing
 * there either, since network location is opt-in and off by default, which also
 * degrades `FUSED_PROVIDER` to plain GNSS. For an app pointed at the sky from
 * outdoors this costs nothing. See
 * docs/adr/0004-built-for-grapheneos-on-a-pixel-9.md.
 */
class AndroidLocationProvider(
    private val context: Context,
    private val locationManager: LocationManager? =
        context.getSystemService(LocationManager::class.java),
    private val updateIntervalMillis: Long = UPDATE_INTERVAL_MILLIS,
    private val maxSeedAgeMillis: Long = MAX_SEED_AGE_MILLIS,
) : LocationProvider {
    @SuppressLint("MissingPermission") // Checked immediately below, before any call that needs it.
    override fun readings(): Flow<LocationReading> =
        callbackFlow {
            val manager = locationManager
            if (manager == null || !hasGpsProvider(manager)) {
                // No GNSS hardware exposed at all. The manifest requires
                // android.hardware.location.gps, so this should be unreachable;
                // treating it as "switched off" is the closest honest answer the
                // contract offers.
                send(LocationReading.ProviderDisabled)
                close()
                awaitClose()
                return@callbackFlow
            }

            if (!hasFineLocationPermission()) {
                // Terminal: without the permission there is nothing to listen to.
                // The flow is cold, so collecting it again after the user grants
                // the permission starts a working stream.
                send(LocationReading.PermissionDenied)
                close()
                awaitClose()
                return@callbackFlow
            }

            if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                // Not terminal: updates can be requested on a disabled provider,
                // and onProviderEnabled arrives if the user switches location on
                // while the app is open.
                send(LocationReading.ProviderDisabled)
            } else {
                send(seedReading(manager))
            }

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    trySend(available(location))
                }

                override fun onProviderDisabled(provider: String) {
                    trySend(LocationReading.ProviderDisabled)
                }

                override fun onProviderEnabled(provider: String) {
                    // Back on, but the first fix is still seconds away.
                    trySend(LocationReading.WaitingForFix)
                }
            }

            // Once a second, no minimum distance: a standing user still needs
            // fresh fixes, because fixes that stop arriving are how the engine
            // learns the position is going stale.
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                updateIntervalMillis,
                0.0f,
                context.mainExecutor,
                listener,
            )

            awaitClose { manager.removeUpdates(listener) }
            // Only the newest fix matters; an older one is never more useful.
        }.conflate()

    /**
     * The last known fix, if it is recent enough to be worth showing.
     *
     * "Recent enough" is one minute. The seed exists only to put something on
     * screen in the second before the first real fix arrives, so the bar is what
     * the user could plausibly have done since: a minute of walking is under a
     * hundred metres, which at the ranges this app deals with is a fraction of a
     * degree of bearing error. A minute in a car is a kilometre and several
     * degrees, so anything older is discarded rather than believed. The honest
     * `ageMillis` on the reading lets the engine discount it further if it wants.
     */
    @SuppressLint("MissingPermission") // Caller checks ACCESS_FINE_LOCATION first.
    private fun seedReading(manager: LocationManager): LocationReading {
        val last = try {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (_: SecurityException) {
            // A permission revoked between the check above and here.
            return LocationReading.PermissionDenied
        } ?: return LocationReading.WaitingForFix

        return if (ageMillis(last) <= maxSeedAgeMillis) available(last) else LocationReading.WaitingForFix
    }

    private fun hasFineLocationPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasGpsProvider(manager: LocationManager): Boolean =
        LocationManager.GPS_PROVIDER in manager.allProviders

    companion object {
        /** One fix a second. More is wasted battery; less feels stale when walking. */
        const val UPDATE_INTERVAL_MILLIS: Long = 1_000L

        /** How old a cached fix may be and still be used to seed the stream. */
        const val MAX_SEED_AGE_MILLIS: Long = 60_000L

        private const val NANOS_PER_MILLI = 1_000_000L

        /**
         * Age measured against the monotonic clock, via `elapsedRealtimeNanos`
         * rather than `time`: wall-clock time can be stepped by NTP or by the
         * user, which would make a fresh fix look hours old.
         */
        private fun ageMillis(location: Location): Long =
            ((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / NANOS_PER_MILLI)
                .coerceAtLeast(0L)

        private fun available(location: Location): LocationReading.Available =
            LocationReading.Available(
                ObserverFix(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    // Height above the WGS84 ellipsoid, not above mean sea level.
                    // The two differ by tens of metres (about 45 m in western
                    // Europe), which is nothing against aircraft at thousands of
                    // metres and sub-degree elevation angles — but it is a real
                    // difference and it was considered, not overlooked. API 34
                    // exposes Location.getMslAltitudeMeters() if it ever matters.
                    // A GNSS fix without an altitude is not a thing in practice;
                    // the explicit zero says that sea level is a deliberate
                    // fallback rather than the platform's default slipping
                    // through unnoticed.
                    altitudeMeters = if (location.hasAltitude()) location.altitude else 0.0,
                    horizontalAccuracyMeters =
                        if (location.hasAccuracy()) location.accuracy.toDouble() else null,
                    ageMillis = ageMillis(location),
                ),
            )
    }
}
