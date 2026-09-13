package systems.montara.flightpointer.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit5.StartStop
import okhttp3.OkHttpClient
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Route
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AdsbdbRouteSourceTest {

    @StartStop
    private val server = MockWebServer()

    private val client = OkHttpClient()

    @AfterTest
    fun tearDown() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "missing fixture $name" }
            .use { it.readBytes().decodeToString() }

    private fun response(code: Int, body: String) = MockResponse.Builder().code(code).body(body).build()

    private fun source(
        positiveTtl: Duration = 30.minutes,
        negativeTtl: Duration = 10.minutes,
    ) = AdsbdbRouteSource(
        baseUrl = server.url("/").toString(),
        requestTimeout = 2.seconds,
        positiveTtl = positiveTtl,
        negativeTtl = negativeTtl,
        client = client,
    )

    private val aca872 = Callsign("ACA872")

    @Test
    fun `maps the real adsbdb body to a Route`(): Unit = runBlocking {
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        val result = source().routeFor(aca872)

        val found = assertIs<RouteResult.Found>(result)
        assertEquals(
            Route(
                airline = "Air Canada",
                originIata = "YYZ",
                originName = "Lester B. Pearson International Airport",
                destinationIata = "CDG",
                destinationName = "Charles de Gaulle International Airport",
            ),
            found.route,
        )
        assertTrue(found.attribution.contains("adsbdb"), found.attribution)
        assertEquals("/v0/callsign/ACA872", server.takeRequest().target)
    }

    @Test
    fun `the callsign is trimmed and upper-cased in the path`(): Unit = runBlocking {
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        source().routeFor(Callsign(" aca872 "))

        assertEquals("/v0/callsign/ACA872", server.takeRequest().target)
    }

    @Test
    fun `a flightroute with no airports still yields a Route`(): Unit = runBlocking {
        server.enqueue(response(200, """{"response":{"flightroute":{"callsign":"XXX1"}}}"""))

        val found = assertIs<RouteResult.Found>(source().routeFor(Callsign("XXX1")))
        assertEquals(Route(), found.route)
    }

    // ---- caching -----------------------------------------------------------

    @Test
    fun `a second lookup of the same callsign is served from memory`(): Unit = runBlocking {
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        val source = source()
        val first = assertIs<RouteResult.Found>(source.routeFor(aca872))
        val second = assertIs<RouteResult.Found>(source.routeFor(aca872))

        assertEquals(first.route, second.route)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `different callsigns do not share a cache entry`(): Unit = runBlocking {
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))
        server.enqueue(response(404, fixture("adsbdb_unknown.json")))

        val source = source()
        assertIs<RouteResult.Found>(source.routeFor(aca872))
        assertIs<RouteResult.NotFound>(source.routeFor(Callsign("ZZZZ999")))

        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a cached route expires`(): Unit = runBlocking {
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        val source = source(positiveTtl = 150.milliseconds)
        assertIs<RouteResult.Found>(source.routeFor(aca872))
        delay(250)
        assertIs<RouteResult.Found>(source.routeFor(aca872))

        assertEquals(2, server.requestCount)
    }

    // ---- misses ------------------------------------------------------------

    @Test
    fun `an unknown callsign is reported as NotFound`(): Unit = runBlocking {
        server.enqueue(response(404, fixture("adsbdb_unknown.json")))

        assertIs<RouteResult.NotFound>(source().routeFor(Callsign("ZZZZ999")))
    }

    @Test
    fun `a miss is cached so the same dead callsign is not looked up twice`(): Unit = runBlocking {
        server.enqueue(response(404, fixture("adsbdb_unknown.json")))

        val source = source()
        assertIs<RouteResult.NotFound>(source.routeFor(Callsign("ZZZZ999")))
        assertIs<RouteResult.NotFound>(source.routeFor(Callsign("ZZZZ999")))

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a cached miss expires`(): Unit = runBlocking {
        server.enqueue(response(404, fixture("adsbdb_unknown.json")))
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        val source = source(negativeTtl = 150.milliseconds)
        assertIs<RouteResult.NotFound>(source.routeFor(aca872))
        delay(250)
        assertIs<RouteResult.Found>(source.routeFor(aca872))
    }

    @Test
    fun `a 200 with no flightroute is a miss, not a crash`(): Unit = runBlocking {
        server.enqueue(response(200, """{"response":{}}"""))

        assertIs<RouteResult.NotFound>(source().routeFor(aca872))
    }

    // ---- failures ----------------------------------------------------------

    @Test
    fun `a server error is reported as failed and is not cached`(): Unit = runBlocking {
        server.enqueue(response(500, "boom"))
        server.enqueue(response(200, fixture("adsbdb_aca872.json")))

        val source = source()
        assertIs<RouteResult.Failed>(source.routeFor(aca872))
        assertIs<RouteResult.Found>(source.routeFor(aca872))

        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a malformed body is reported as failed`(): Unit = runBlocking {
        server.enqueue(response(200, "<html>gateway</html>"))

        assertIs<RouteResult.Failed>(source().routeFor(aca872))
    }

    @Test
    fun `an unreachable server is reported as failed`(): Unit = runBlocking {
        val source = source()
        server.close()

        assertIs<RouteResult.Failed>(source.routeFor(aca872))
    }

    @Test
    fun `defaults are the documented ones`() {
        assertEquals(30.minutes, AdsbdbRouteSource.POSITIVE_TTL)
        assertEquals(10.minutes, AdsbdbRouteSource.NEGATIVE_TTL)
        assertEquals(6.seconds, AdsbdbRouteSource.REQUEST_TIMEOUT)
    }
}
