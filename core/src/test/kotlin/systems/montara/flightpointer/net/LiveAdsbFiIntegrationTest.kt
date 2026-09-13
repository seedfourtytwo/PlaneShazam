package systems.montara.flightpointer.net

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import systems.montara.flightpointer.model.Units
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Hits the real adsb.fi. Skipped unless `FLIGHTPOINTER_LIVE=1` is set, so an
 * offline build — or a build on a machine the provider has rate limited — never
 * goes red for it.
 *
 * Run it on purpose: `FLIGHTPOINTER_LIVE=1 ./gradlew :core:test`
 *
 * Its job is early warning. If adsb.fi renames a field or changes the shape of
 * the envelope, the parser starts returning nothing and this is what says so.
 */
@EnabledIfEnvironmentVariable(named = "FLIGHTPOINTER_LIVE", matches = "1")
class LiveAdsbFiIntegrationTest {

    @Test
    fun `the live adsb_fi feed still parses into traffic`(): Unit = runBlocking {
        // Heathrow: busy enough that an empty answer means something is wrong.
        val result = AdsbTrafficSource().trafficNear(
            latitude = 51.47,
            longitude = -0.45,
            radiusMeters = Units.nauticalMilesToMeters(25.0),
        )

        val success = assertIs<TrafficResult.Success>(result)
        assertTrue(success.traffic.isNotEmpty(), "no traffic over Heathrow — has the response shape changed?")
        assertTrue(
            success.traffic.all { it.fix.altitudeMeters > 0.0 },
            "an aircraft came through with no usable altitude",
        )
        assertTrue(
            success.traffic.any { it.callsign != null },
            "not one callsign parsed — check the `flight` field",
        )
    }
}
