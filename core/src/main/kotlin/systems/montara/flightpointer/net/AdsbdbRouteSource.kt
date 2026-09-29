package systems.montara.flightpointer.net

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Route
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Route lookup over adsbdb.
 *
 * The cache is in memory and dies with the process, deliberately. adsbdb's data
 * is licensed for query-and-display only: it may not be incorporated into
 * another database, so nothing here may be written to disk. A short-lived map
 * that stops us asking the same question twice in one session is the most we
 * are entitled to keep.
 */
class AdsbdbRouteSource(
    private val baseUrl: String = "https://api.adsbdb.com/",
    requestTimeout: Duration = REQUEST_TIMEOUT,
    private val positiveTtl: Duration = POSITIVE_TTL,
    private val negativeTtl: Duration = NEGATIVE_TTL,
    client: OkHttpClient = OkHttpClient(),
) : RouteSource {

    private val http: OkHttpClient = client.newBuilder()
        .callTimeout(requestTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .build()

    private class CacheEntry(val result: RouteResult, val expiresAtMillis: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    override suspend fun routeFor(callsign: Callsign): RouteResult {
        val key = callsign.value.trim().uppercase(Locale.ROOT)

        cached(key)?.let { return it }

        val result = fetch(key)
        // Failures are not cached: a dropped connection says nothing about the
        // route, and caching it would hide the answer until the TTL ran out.
        when (result) {
            is RouteResult.Found -> store(key, result, positiveTtl)
            RouteResult.NotFound -> store(key, result, negativeTtl)
            is RouteResult.Failed -> Unit
        }
        return result
    }

    private fun cached(key: String): RouteResult? {
        val entry = cache[key] ?: return null
        if (nowMillis() >= entry.expiresAtMillis) {
            cache.remove(key)
            return null
        }
        return entry.result
    }

    private fun store(key: String, result: RouteResult, ttl: Duration) {
        cache[key] = CacheEntry(result, nowMillis() + ttl.inWholeMilliseconds)
    }

    private suspend fun fetch(callsign: String): RouteResult {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v0/callsign/" + callsign)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val body = try {
            execute(request).use { response ->
                when {
                    // An unknown callsign answers 404 with {"response":"unknown callsign"}.
                    response.code == HTTP_NOT_FOUND -> return RouteResult.NotFound
                    !response.isSuccessful -> return RouteResult.Failed("HTTP ${response.code}")
                    else -> response.body.string()
                }
            }
        } catch (e: IOException) {
            return RouteResult.Failed(e.message ?: e::class.simpleName.orEmpty())
        }

        // An unreadable body is a failure, not a miss. Calling it a miss would
        // cache a broken gateway as "this flight has no route" for ten minutes.
        val root = try {
            adsbJson.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return RouteResult.Failed("unreadable route response")

        // `response` is an object on a hit and the string "unknown callsign"
        // on a miss, so anything that is not an object means no route.
        val flightRoute = (root["response"] as? JsonObject)?.get("flightroute") as? JsonObject
            ?: return RouteResult.NotFound

        return try {
            RouteResult.Found(
                route = adsbJson.decodeFromJsonElement(FlightRouteDto.serializer(), flightRoute).toRoute(),
                attribution = ATTRIBUTION,
            )
        } catch (e: Exception) {
            RouteResult.Failed(e.message ?: "unreadable route response")
        }
    }

    private suspend fun execute(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            // A response that lands after cancellation has nobody to close it.
            override fun onResponse(call: Call, response: Response) =
                continuation.resume(response) { _, _, _ -> response.close() }
        })
    }

    companion object {
        /** A route does not change mid-flight, so one poll session is plenty. */
        val POSITIVE_TTL: Duration = 30.minutes

        /** Shorter: a callsign missing now may be filled in later today. */
        val NEGATIVE_TTL: Duration = 10.minutes

        val REQUEST_TIMEOUT: Duration = 6.seconds

        const val ATTRIBUTION: String = "Route data by adsbdb.com — https://www.adsbdb.com"

        private const val HTTP_NOT_FOUND = 404
        private const val USER_AGENT = "flightPointer (https://github.com/flightpointer)"

        private fun nowMillis(): Long = System.nanoTime() / 1_000_000L
    }
}

/** adsbdb's `response.flightroute` object. */
@Serializable
internal data class FlightRouteDto(
    val callsign: String? = null,
    @SerialName("callsign_iata") val callsignIata: String? = null,
    val airline: AirlineDto? = null,
    val origin: AirportDto? = null,
    val destination: AirportDto? = null,
) {
    fun toRoute(): Route = Route(
        airline = airline?.name?.trim()?.takeIf { it.isNotBlank() },
        originIata = origin?.iataCode?.trim()?.takeIf { it.isNotBlank() },
        originName = origin?.name?.trim()?.takeIf { it.isNotBlank() },
        destinationIata = destination?.iataCode?.trim()?.takeIf { it.isNotBlank() },
        destinationName = destination?.name?.trim()?.takeIf { it.isNotBlank() },
    )
}

@Serializable
internal data class AirlineDto(
    val name: String? = null,
    val icao: String? = null,
    val iata: String? = null,
)

@Serializable
internal data class AirportDto(
    val name: String? = null,
    val municipality: String? = null,
    @SerialName("iata_code") val iataCode: String? = null,
    @SerialName("icao_code") val icaoCode: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevation: Double? = null,
)
