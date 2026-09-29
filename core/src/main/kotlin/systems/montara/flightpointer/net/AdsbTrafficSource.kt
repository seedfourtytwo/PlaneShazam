package systems.montara.flightpointer.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import systems.montara.flightpointer.model.Units
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Polls the keyless ADSBExchange-v2 feeds over OkHttp.
 *
 * Providers are tried in order. A provider that fails is put in the corner for
 * [providerCooldown] instead of being retried on every poll — these feeds are
 * free and run on donated receivers, and a phone polling every second would
 * otherwise turn one bad minute into a sustained hammering.
 *
 * Requests are spaced by [minRequestInterval] across *all* providers, because
 * the published limit is per IP, not per host.
 */
class AdsbTrafficSource(
    private val providers: List<AdsbProvider> = AdsbProvider.defaults(),
    requestTimeout: Duration = REQUEST_TIMEOUT,
    private val minRequestInterval: Duration = MIN_REQUEST_INTERVAL,
    private val providerCooldown: Duration = PROVIDER_COOLDOWN,
    private val timeoutCooldown: Duration = TIMEOUT_COOLDOWN,
    client: OkHttpClient = OkHttpClient(),
) : TrafficSource {

    private val http: OkHttpClient = client.newBuilder()
        .callTimeout(requestTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
        .build()

    /** Provider name -> the monotonic millisecond it may be used again. */
    private val cooldownUntil = ConcurrentHashMap<String, Long>()

    private val throttle = Mutex()
    private var lastRequestAt: Long = Long.MIN_VALUE

    /** What went wrong last, so a fully cooled-down fleet still says something useful. */
    @Volatile
    private var lastFailure: TrafficResult? = null

    override suspend fun trafficNear(latitude: Double, longitude: Double, radiusMeters: Double): TrafficResult {
        val lat = format(latitude)
        val lon = format(longitude)
        val nauticalMiles = toNauticalMiles(radiusMeters)

        var failure: TrafficResult? = null
        for (provider in providers) {
            if (isCoolingDown(provider)) continue

            when (val outcome = poll(provider, lat, lon, nauticalMiles)) {
                is TrafficResult.Success -> {
                    lastFailure = null
                    return outcome
                }

                else -> {
                    // Being offline is our problem, not the provider's. Cooling
                    // them down for it would leave the app mute for ten minutes
                    // after the user walks back into signal. A timeout might be
                    // either, so it earns only a short rest.
                    when {
                        outcome is TrafficResult.NoNetwork -> Unit
                        outcome is TrafficResult.ProviderError && outcome.detail == TIMED_OUT ->
                            startCooldown(provider, timeoutCooldown)
                        else -> startCooldown(provider, providerCooldown)
                    }
                    failure = outcome
                }
            }
        }

        // Every provider is either cooling down or has just failed.
        val result = failure ?: lastFailure ?: TrafficResult.ProviderError(
            provider = providers.firstOrNull()?.name ?: "none",
            detail = "no providers configured",
        )
        lastFailure = result
        return result
    }

    private suspend fun poll(
        provider: AdsbProvider,
        latitude: String,
        longitude: String,
        nauticalMiles: Int,
    ): TrafficResult {
        val request = Request.Builder()
            .url(provider.urlFor(latitude, longitude, nauticalMiles))
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val body = try {
            awaitThrottle()
            execute(request).use { response ->
                when {
                    response.code == HTTP_TOO_MANY_REQUESTS -> return TrafficResult.RateLimited(provider.name)
                    !response.isSuccessful -> return TrafficResult.ProviderError(
                        provider = provider.name,
                        detail = "HTTP ${response.code}",
                    )

                    else -> response.body.string()
                }
            }
        } catch (e: IOException) {
            return e.asFailure(provider.name)
        }

        return try {
            TrafficResult.Success(
                traffic = AdsbTrafficParser.parse(body),
                provider = provider.name,
                attribution = provider.attribution,
            )
        } catch (e: TrafficParseException) {
            TrafficResult.ProviderError(provider.name, e.message ?: "unreadable response")
        }
    }

    /**
     * A timeout is reported as the provider's fault, but it cannot tell a slow
     * provider from a weak signal, so it is cooled down only briefly.
     */
    private fun IOException.asFailure(provider: String): TrafficResult = when (this) {
        is SocketTimeoutException -> TrafficResult.ProviderError(provider, TIMED_OUT)
        is UnknownHostException, is ConnectException, is NoRouteToHostException ->
            TrafficResult.NoNetwork(message ?: this::class.simpleName.orEmpty())
        // OkHttp reports a whole-call timeout as a plain InterruptedIOException.
        is InterruptedIOException -> TrafficResult.ProviderError(provider, TIMED_OUT)
        else -> TrafficResult.ProviderError(provider, message ?: this::class.simpleName.orEmpty())
    }

    private fun isCoolingDown(provider: AdsbProvider): Boolean {
        val until = cooldownUntil[provider.name] ?: return false
        if (nowMillis() >= until) {
            cooldownUntil.remove(provider.name)
            return false
        }
        return true
    }

    private fun startCooldown(provider: AdsbProvider, cooldown: Duration) {
        cooldownUntil[provider.name] = nowMillis() + cooldown.inWholeMilliseconds
    }

    /** Holds every outbound request at least [minRequestInterval] apart. */
    private suspend fun awaitThrottle() {
        val intervalMillis = minRequestInterval.inWholeMilliseconds
        if (intervalMillis <= 0L) return
        throttle.withLock {
            val waitFor = lastRequestAt + intervalMillis - nowMillis()
            if (lastRequestAt != Long.MIN_VALUE && waitFor > 0L) delay(waitFor)
            lastRequestAt = nowMillis()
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
        /** adsb.fi allows one request per second per IP; 1.1s leaves room for clock slop. */
        val MIN_REQUEST_INTERVAL: Duration = 1100.milliseconds

        /** Long enough that a wobbling provider is genuinely left alone. */
        val PROVIDER_COOLDOWN: Duration = 10.minutes

        /** A few polls' rest: enough to ease off a slow provider, short enough to recover from a weak signal. */
        val TIMEOUT_COOLDOWN: Duration = 30.seconds

        /** A fix older than a few seconds is useless anyway, so do not wait forever for one. */
        val REQUEST_TIMEOUT: Duration = 6.seconds

        /** The largest radius the feeds accept, in nautical miles. */
        private const val MAX_RADIUS_NM = 250

        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val TIMED_OUT = "timed out"
        private const val USER_AGENT = "flightPointer (https://github.com/flightpointer)"

        private fun nowMillis(): Long = System.nanoTime() / 1_000_000L

        /** Fixed decimals in the root locale: the path must not pick up a comma or an exponent. */
        private fun format(degrees: Double): String = String.format(Locale.ROOT, "%.5f", degrees)

        /** Rounded up so the caller never gets less sky than it asked for. */
        private fun toNauticalMiles(meters: Double): Int =
            ceil(Units.metersToNauticalMiles(meters)).toInt().coerceIn(1, MAX_RADIUS_NM)
    }
}
