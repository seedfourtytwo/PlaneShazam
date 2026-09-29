package systems.montara.flightpointer.net

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit5.StartStop
import okhttp3.OkHttpClient
import systems.montara.flightpointer.model.Units
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AdsbTrafficSourceTest {

    @StartStop
    private val primary = MockWebServer()

    @StartStop
    private val fallback = MockWebServer()

    private val client = OkHttpClient()

    @AfterTest
    fun tearDown() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "missing fixture $name" }
            .use { it.readBytes().decodeToString() }

    private fun ok(body: String) = MockResponse.Builder().code(200).body(body).build()

    private fun status(code: Int) = MockResponse.Builder().code(code).body("""{"msg":"nope"}""").build()

    private fun slow(body: String, delay: Duration) = MockResponse.Builder()
        .code(200)
        .body(body)
        .headersDelay(delay.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .build()

    private fun source(
        requestTimeout: Duration = 2.seconds,
        minRequestInterval: Duration = Duration.ZERO,
        providerCooldown: Duration = 10.minutes,
        timeoutCooldown: Duration = 30.seconds,
    ) = AdsbTrafficSource(
        providers = listOf(
            AdsbProvider.adsbFi(primary.url("/").toString()),
            AdsbProvider.adsbLol(fallback.url("/").toString()),
        ),
        requestTimeout = requestTimeout,
        minRequestInterval = minRequestInterval,
        providerCooldown = providerCooldown,
        timeoutCooldown = timeoutCooldown,
        client = client,
    )

    private val radius = Units.nauticalMilesToMeters(25.0)

    // ---- happy path --------------------------------------------------------

    @Test
    fun `success carries traffic, provider name and attribution`(): Unit = runBlocking {
        primary.enqueue(ok(fixture("adsbfi_heathrow.json")))

        val result = source().trafficNear(51.47, -0.45, radius)

        val success = assertIs<TrafficResult.Success>(result)
        assertEquals(33, success.traffic.size)
        assertEquals("adsb.fi", success.provider)
        assertTrue(success.attribution.contains("https://adsb.fi"), success.attribution)
        assertEquals(0, fallback.requestCount)
    }

    @Test
    fun `radius in metres becomes nautical miles in the path`(): Unit = runBlocking {
        primary.enqueue(ok(fixture("adsbfi_empty_ocean.json")))

        source().trafficNear(51.47, -0.45, radius)

        assertEquals("/lat/51.47000/lon/-0.45000/dist/25", primary.takeRequest().target)
    }

    @Test
    fun `the fallback provider uses its own path shape`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val result = source().trafficNear(51.47, -0.45, radius)

        assertIs<TrafficResult.Success>(result)
        assertEquals("/v2/point/51.47000/-0.45000/25", fallback.takeRequest().target)
    }

    @Test
    fun `an empty sky is a success, not an error`(): Unit = runBlocking {
        primary.enqueue(ok(fixture("adsbfi_empty_ocean.json")))

        val result = source().trafficNear(0.0, -140.0, radius)

        assertEquals(emptyList(), assertIs<TrafficResult.Success>(result).traffic)
    }

    // ---- fallback ----------------------------------------------------------

    @Test
    fun `a 429 from the primary falls back to the second provider`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val result = source().trafficNear(51.47, -0.45, radius)

        val success = assertIs<TrafficResult.Success>(result)
        assertEquals("adsb.lol", success.provider)
        assertEquals(31, success.traffic.size)
        assertEquals(1, primary.requestCount)
        assertEquals(1, fallback.requestCount)
    }

    @Test
    fun `a timeout on the primary falls back to the second provider`(): Unit = runBlocking {
        primary.enqueue(slow(fixture("adsbfi_heathrow.json"), 800.milliseconds))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val result = source(requestTimeout = 200.milliseconds).trafficNear(51.47, -0.45, radius)

        assertEquals("adsb.lol", assertIs<TrafficResult.Success>(result).provider)
    }

    @Test
    fun `a malformed body falls back to the second provider`(): Unit = runBlocking {
        primary.enqueue(ok("<html>502 Bad Gateway</html>"))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val result = source().trafficNear(51.47, -0.45, radius)

        assertEquals("adsb.lol", assertIs<TrafficResult.Success>(result).provider)
    }

    // ---- failure reporting -------------------------------------------------

    @Test
    fun `both providers rate limited reports RATE_LIMITED`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(status(429))

        val result = source().trafficNear(51.47, -0.45, radius)

        assertEquals("adsb.lol", assertIs<TrafficResult.RateLimited>(result).provider)
    }

    @Test
    fun `both providers failing reports PROVIDER_ERROR`(): Unit = runBlocking {
        primary.enqueue(status(500))
        fallback.enqueue(status(503))

        val result = source().trafficNear(51.47, -0.45, radius)

        val error = assertIs<TrafficResult.ProviderError>(result)
        assertEquals("adsb.lol", error.provider)
        assertTrue(error.detail.contains("503"), error.detail)
    }

    @Test
    fun `a malformed body from every provider reports PROVIDER_ERROR`(): Unit = runBlocking {
        primary.enqueue(ok("<html>nope</html>"))
        fallback.enqueue(ok("<html>nope</html>"))

        val result = source().trafficNear(51.47, -0.45, radius)

        assertIs<TrafficResult.ProviderError>(result)
    }

    @Test
    fun `unreachable providers report NO_NETWORK`(): Unit = runBlocking {
        primary.close()
        fallback.close()

        val result = source().trafficNear(51.47, -0.45, radius)

        assertIs<TrafficResult.NoNetwork>(result)
    }

    // ---- cooldown ----------------------------------------------------------

    @Test
    fun `a failing provider is not asked again while it is cooling down`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val source = source()
        assertIs<TrafficResult.Success>(source.trafficNear(51.47, -0.45, radius))
        assertIs<TrafficResult.Success>(source.trafficNear(51.47, -0.45, radius))

        assertEquals(1, primary.requestCount, "cooled-down provider was hammered again")
        assertEquals(2, fallback.requestCount)
    }

    @Test
    fun `a provider is asked again once its cooldown expires`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))
        primary.enqueue(ok(fixture("adsbfi_heathrow.json")))

        val source = source(providerCooldown = 150.milliseconds)
        assertEquals("adsb.lol", assertIs<TrafficResult.Success>(source.trafficNear(51.47, -0.45, radius)).provider)
        kotlinx.coroutines.delay(250)
        assertEquals("adsb.fi", assertIs<TrafficResult.Success>(source.trafficNear(51.47, -0.45, radius)).provider)
    }

    @Test
    fun `when every provider is cooling down the last failure is reported rather than a new request`(): Unit = runBlocking {
        primary.enqueue(status(429))
        fallback.enqueue(status(429))

        val source = source()
        assertIs<TrafficResult.RateLimited>(source.trafficNear(51.47, -0.45, radius))
        val second = source.trafficNear(51.47, -0.45, radius)

        assertIs<TrafficResult.RateLimited>(second)
        assertEquals(1, primary.requestCount)
        assertEquals(1, fallback.requestCount)
    }

    @Test
    fun `being offline does not cool a provider down`(): Unit = runBlocking {
        // If the phone has no signal that is our fault, not the provider's:
        // locking them out for ten minutes would leave the app dead after the
        // user walks back into coverage.
        primary.close()
        fallback.close()

        val source = source()
        assertIs<TrafficResult.NoNetwork>(source.trafficNear(51.47, -0.45, radius))
        assertIs<TrafficResult.NoNetwork>(source.trafficNear(51.47, -0.45, radius))
    }

    @Test
    fun `a timeout cools a provider down only briefly`(): Unit = runBlocking {
        // On a weak cellular link every provider times out together. The full
        // cooldown would then keep the app mute for ten minutes after the
        // signal came back.
        primary.enqueue(slow(fixture("adsbfi_heathrow.json"), 800.milliseconds))
        fallback.enqueue(slow(fixture("adsblol_heathrow.json"), 800.milliseconds))
        primary.enqueue(ok(fixture("adsbfi_heathrow.json")))

        val source = source(requestTimeout = 200.milliseconds, timeoutCooldown = 150.milliseconds)
        assertIs<TrafficResult.ProviderError>(source.trafficNear(51.47, -0.45, radius))
        kotlinx.coroutines.delay(250)

        assertEquals("adsb.fi", assertIs<TrafficResult.Success>(source.trafficNear(51.47, -0.45, radius)).provider)
    }

    @Test
    fun `a timed out provider is not asked again straight away`(): Unit = runBlocking {
        primary.enqueue(slow(fixture("adsbfi_heathrow.json"), 800.milliseconds))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val source = source(requestTimeout = 200.milliseconds)
        source.trafficNear(51.47, -0.45, radius)
        source.trafficNear(51.47, -0.45, radius)

        assertEquals(1, primary.requestCount)
    }

    // ---- rate limiting -----------------------------------------------------

    @Test
    fun `outbound requests are spaced by the minimum interval`(): Unit = runBlocking {
        primary.enqueue(ok(fixture("adsbfi_empty_ocean.json")))
        primary.enqueue(ok(fixture("adsbfi_empty_ocean.json")))

        val source = source(minRequestInterval = 400.milliseconds)
        val startedAt = System.nanoTime()
        source.trafficNear(51.47, -0.45, radius)
        source.trafficNear(51.47, -0.45, radius)
        val elapsed = (System.nanoTime() - startedAt) / 1_000_000

        assertTrue(elapsed >= 400, "second request was not spaced out: ${elapsed}ms")
        assertEquals(2, primary.requestCount)
    }

    @Test
    fun `the fallback request also waits for the rate limiter`(): Unit = runBlocking {
        // The limit is per IP, not per provider, so switching providers is no
        // excuse to fire two requests back to back.
        primary.enqueue(status(429))
        fallback.enqueue(ok(fixture("adsblol_heathrow.json")))

        val source = source(minRequestInterval = 400.milliseconds)
        val startedAt = System.nanoTime()
        source.trafficNear(51.47, -0.45, radius)
        val elapsed = (System.nanoTime() - startedAt) / 1_000_000

        assertTrue(elapsed >= 400, "fallback request skipped the rate limiter: ${elapsed}ms")
    }

    @Test
    fun `with no providers configured nothing is silently reported as an empty sky`(): Unit = runBlocking {
        val result = AdsbTrafficSource(providers = emptyList(), client = client)
            .trafficNear(51.47, -0.45, radius)

        assertIs<TrafficResult.ProviderError>(result)
    }

    // ---- documented defaults ----------------------------------------------

    @Test
    fun `defaults match what the providers ask for`() {
        assertEquals(1100.milliseconds, AdsbTrafficSource.MIN_REQUEST_INTERVAL)
        assertEquals(6.seconds, AdsbTrafficSource.REQUEST_TIMEOUT)
        assertEquals(10.minutes, AdsbTrafficSource.PROVIDER_COOLDOWN)

        val providers = AdsbProvider.defaults()
        assertEquals(listOf("adsb.fi", "adsb.lol"), providers.map { it.name })
        assertTrue(providers.all { it.attribution.contains("https://") })
    }
}
