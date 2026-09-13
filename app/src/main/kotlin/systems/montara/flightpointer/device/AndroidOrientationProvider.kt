package systems.montara.flightpointer.device

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Display
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import systems.montara.flightpointer.engine.DeviceOrientation
import systems.montara.flightpointer.engine.ObserverFix
import systems.montara.flightpointer.engine.OrientationProvider
import systems.montara.flightpointer.engine.OrientationReading
import systems.montara.flightpointer.model.OrientationAccuracy
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which way the phone is pointed, from `TYPE_ROTATION_VECTOR`.
 *
 * ## Axis convention
 *
 * The matrix handed out satisfies [DeviceOrientation]: it rotates a **device**
 * vector into world ENU coordinates (east, north, up) referenced to **true**
 * north. That is the direction `getRotationMatrixFromVector` already produces,
 * so it is passed straight through — never transposed. Its columns are therefore
 * the device axes in ENU, after the display remap below:
 *
 * - column 0 = device +x, across the screen to the right
 * - column 1 = device +y, up out of the top of the screen
 * - column 2 = device +z, out of the screen face towards the user
 *
 * so the rear camera looks along device **-z**, which both consumers read as
 * `rotationMatrix.column(2) * -1.0`. `CameraProjection.project` pulls the device
 * axes out of the same columns, so a [DeviceOrientation] is passed to it
 * unchanged.
 *
 * Only the reference frame is corrected here, by rotating the world by the local
 * magnetic declination — see [OrientationMath.deviceToWorldMatrix] for why that
 * has to be a left multiplication.
 *
 * ## GrapheneOS
 *
 * The "Sensors" permission is granted by default, can be revoked by the user,
 * and cannot be requested. When it is revoked, `getDefaultSensor` still returns
 * a sensor and `onSensorChanged` is simply never called — so availability is
 * inferred from `registerListener`'s return value and from a timeout on the
 * first event, never from a null check. See
 * docs/adr/0004-built-for-grapheneos-on-a-pixel-9.md.
 *
 * @param currentFix where the observer is, if known, read fresh on each event so
 *   the magnetic declination can be kept current. Until a fix exists the
 *   declination is zero: the engine draws nothing without a fix, so a
 *   magnetic-north matrix for those first few seconds is never seen by the user.
 */
class AndroidOrientationProvider(
    private val sensorManager: SensorManager,
    private val currentFix: () -> ObserverFix?,
    private val displayRotation: () -> Int,
    private val firstEventTimeoutMillis: Long = FIRST_EVENT_TIMEOUT_MILLIS,
) : OrientationProvider {
    /**
     * The usual way to build one: everything but the observer's position comes
     * from the [context].
     */
    constructor(
        context: Context,
        currentFix: () -> ObserverFix?,
    ) : this(
        sensorManager = context.getSystemService(SensorManager::class.java),
        currentFix = currentFix,
        displayRotation = { defaultDisplayRotation(context) },
    )

    override fun readings(): Flow<OrientationReading> =
        callbackFlow {
            val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (sensor == null) {
                // The only honest route to Unavailable. A *non*-null sensor, by
                // contrast, proves nothing at all on GrapheneOS.
                send(OrientationReading.Unavailable)
                close()
                awaitClose()
                return@callbackFlow
            }

            // Sensor callbacks are cheap but arrive at ~50 Hz (SENSOR_DELAY_GAME
            // is 20 ms); keeping them off the main thread keeps that out of the
            // frame budget of a camera preview.
            val sensorThread = HandlerThread("planeshazam-orientation").apply { start() }
            val firstEventSeen = AtomicBoolean(false)
            val listener = RotationVectorListener(
                displayRotation = displayRotation,
                currentFix = currentFix,
                firstEventSeen = firstEventSeen,
                emit = { reading -> trySend(reading) },
            )

            val registered = sensorManager.registerListener(
                listener,
                sensor,
                SensorManager.SENSOR_DELAY_GAME,
                Handler(sensorThread.looper),
            )
            if (!registered) {
                // A refused registration is the loud version of a denied
                // "Sensors" permission. Nothing was registered, so there is
                // nothing to unregister.
                send(OrientationReading.Blocked)
                sensorThread.quitSafely()
                close()
                awaitClose()
                return@callbackFlow
            }

            // The quiet version: registration succeeds and no event ever comes.
            // Two seconds is far longer than the ~20 ms a working rotation vector
            // takes to deliver its first sample, and short enough that the user
            // is told what to do before they conclude the app is broken. The
            // listener stays registered afterwards, so if an event does turn up
            // late the next emission corrects the state by itself.
            launch {
                delay(firstEventTimeoutMillis)
                if (!firstEventSeen.get()) send(OrientationReading.Blocked)
            }

            awaitClose {
                sensorManager.unregisterListener(listener)
                sensorThread.quitSafely()
            }
        // Orientation is a "latest value wins" signal: an older reading is never
        // more useful than a newer one, and every emission that reaches the UI
        // costs a recomposition.
        }.conflate()

    /**
     * The listener, kept as a named class rather than an anonymous object so its
     * mutable state is visibly confined to one thread: every callback below is
     * delivered on the provider's sensor `HandlerThread`.
     */
    private class RotationVectorListener(
        private val displayRotation: () -> Int,
        private val currentFix: () -> ObserverFix?,
        private val firstEventSeen: AtomicBoolean,
        private val emit: (OrientationReading) -> Unit,
    ) : SensorEventListener {
        private val naturalMatrix = FloatArray(MATRIX_SIZE)
        private val screenMatrix = FloatArray(MATRIX_SIZE)
        private var lastEmitNanos = 0L
        private var accuracy = OrientationAccuracy.UNRELIABLE
        private var declination: CachedDeclination? = null

        override fun onSensorChanged(event: SensorEvent) {
            firstEventSeen.set(true)

            // Throttled against the monotonic clock rather than event.timestamp,
            // whose base is not consistent across vendors.
            val nowNanos = SystemClock.elapsedRealtimeNanos()
            if (lastEmitNanos != 0L && nowNanos - lastEmitNanos < MIN_EMIT_INTERVAL_NANOS) return
            lastEmitNanos = nowNanos

            SensorManager.getRotationMatrixFromVector(naturalMatrix, event.values)

            // The sensor matrix is relative to the device's *natural*
            // orientation. On a Pixel 9 that is portrait and the activity is
            // locked to portrait, so this remap is the identity today — it is
            // written anyway, driven by the live display rotation, so that adding
            // a landscape layout does not silently rotate every bubble by 90
            // degrees.
            val axes = remapAxes(ScreenRotation.ofSurfaceRotation(displayRotation()))
            val remapped = SensorManager.remapCoordinateSystem(
                naturalMatrix,
                axes.first,
                axes.second,
                screenMatrix,
            )
            val deviceToMagneticWorld = if (remapped) screenMatrix else naturalMatrix

            emit(
                OrientationReading.Available(
                    DeviceOrientation(
                        rotationMatrix = OrientationMath.deviceToWorldMatrix(
                            deviceToMagneticWorld,
                            declinationDegrees(),
                        ),
                        accuracy = accuracy,
                    ),
                ),
            )
        }

        override fun onAccuracyChanged(
            sensor: Sensor?,
            newAccuracy: Int,
        ) {
            // This is what tells the user to wave the phone in a figure of eight,
            // so it is carried on every reading rather than dropped.
            accuracy = OrientationMath.orientationAccuracy(newAccuracy)
        }

        /**
         * The local magnetic declination, recomputed only when the observer has
         * moved a kilometre or the day has changed. `GeomagneticField` is a
         * spherical-harmonic evaluation; doing it per event at 50 Hz would burn
         * battery for a number that changes over months.
         */
        private fun declinationDegrees(): Double {
            val fix = currentFix() ?: return 0.0
            // Wall-clock time, not uptime: the World Magnetic Model is indexed by
            // calendar date.
            val nowMillis = System.currentTimeMillis()
            val cached = declination
            if (!OrientationMath.isDeclinationStale(cached, fix.latitude, fix.longitude, nowMillis)) {
                return cached?.declinationDegrees ?: 0.0
            }
            val field = GeomagneticField(
                fix.latitude.toFloat(),
                fix.longitude.toFloat(),
                fix.altitudeMeters.toFloat(),
                nowMillis,
            )
            val fresh = CachedDeclination(
                latitude = fix.latitude,
                longitude = fix.longitude,
                dayIndex = OrientationMath.dayIndex(nowMillis),
                declinationDegrees = field.declination.toDouble(),
            )
            declination = fresh
            return fresh.declinationDegrees
        }
    }

    companion object {
        /** Long enough to be certain, short enough that the user is not left guessing. */
        const val FIRST_EVENT_TIMEOUT_MILLIS: Long = 2_000L

        /** About 30 readings a second; the sensor offers roughly 50. */
        private const val MIN_EMIT_INTERVAL_NANOS: Long = 1_000_000_000L / 30L

        private const val MATRIX_SIZE = 9

        /**
         * The axis pair that turns a natural-orientation matrix into one aligned
         * with the displayed content, for `remapCoordinateSystem`.
         */
        private fun remapAxes(rotation: ScreenRotation): Pair<Int, Int> =
            when (rotation) {
                ScreenRotation.NATURAL -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                ScreenRotation.QUARTER_TURN -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                ScreenRotation.HALF_TURN -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                ScreenRotation.THREE_QUARTER_TURN -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            }

        /**
         * The default display's rotation, via `DisplayManager` so that it works
         * from any context — `Context.getDisplay()` throws for a context that is
         * not attached to a display, such as an application context.
         */
        private fun defaultDisplayRotation(context: Context): Int =
            context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.rotation
                ?: 0
    }
}
