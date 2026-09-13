package systems.montara.flightpointer.net

import systems.montara.flightpointer.model.Traffic

/** Live traffic around a point on the ground. */
interface TrafficSource {
    /**
     * @param radiusMeters how far around the point to look. SI, like everything
     *   else in the core; providers are asked in nautical miles behind the scenes.
     */
    suspend fun trafficNear(latitude: Double, longitude: Double, radiusMeters: Double): TrafficResult
}

/**
 * The outcome of one poll.
 *
 * These four cases are kept apart on purpose. "No aircraft overhead", "you are
 * offline", "we are asking too fast" and "the provider is broken" all look like
 * an empty sky to the user, and each needs a different thing said about it, so
 * they must not be collapsed into an empty list or a thrown exception.
 */
sealed interface TrafficResult {

    /**
     * @param provider which provider answered, e.g. `adsb.fi`
     * @param attribution credit line that must be shown with this data, with a
     *   link — adsb.fi's terms of use require it.
     */
    data class Success(
        val traffic: List<Traffic>,
        val provider: String,
        val attribution: String,
    ) : TrafficResult

    /** The device could not reach any provider: no signal, or DNS is dead. */
    data class NoNetwork(val detail: String) : TrafficResult

    /** We asked too often. Backing off is the only fix. */
    data class RateLimited(val provider: String) : TrafficResult

    /** The provider answered, but not with usable data. */
    data class ProviderError(val provider: String, val detail: String) : TrafficResult
}
