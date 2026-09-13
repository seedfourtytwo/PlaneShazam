package systems.montara.flightpointer.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Wire types for the ADSBExchange-v2 response shape, which adsb.fi and adsb.lol
 * both speak. Values here are raw feed units — feet, knots, feet per minute —
 * and are converted to SI in [AdsbTrafficParser]. Nothing outside this package
 * should see these types.
 */

/** Lenient and forgiving: feeds add fields without warning, and we only want a handful. */
internal val adsbJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * One aircraft in the feed.
 *
 * [altBaro] is deliberately a raw [JsonElement]: the feed puts the string
 * `"ground"` there for aircraft that are not airborne, so it is not a number.
 */
@Serializable
internal data class AdsbAircraftDto(
    val hex: String? = null,
    /** Callsign, space padded to eight characters by the feed. */
    val flight: String? = null,
    /** Registration (tail number). */
    val r: String? = null,
    /** ICAO type code, e.g. `B77W`. */
    val t: String? = null,
    /** Human readable type, e.g. `BOEING 777-300ER`. adsb.fi only. */
    val desc: String? = null,
    @SerialName("alt_baro") val altBaro: JsonElement? = null,
    /** Geometric (GNSS) altitude in feet. */
    @SerialName("alt_geom") val altGeom: Double? = null,
    /** Ground speed in knots. */
    val gs: Double? = null,
    /** Track over the ground, degrees from true north. */
    val track: Double? = null,
    @SerialName("mag_heading") val magHeading: Double? = null,
    /** Barometric vertical rate, feet per minute. */
    @SerialName("baro_rate") val baroRate: Double? = null,
    /** Geometric vertical rate, feet per minute. */
    @SerialName("geom_rate") val geomRate: Double? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    /** Age of the position report in seconds. */
    @SerialName("seen_pos") val seenPos: Double? = null,
    /** Distance from the queried point, nautical miles. */
    val dst: Double? = null,
    /** Bearing from the queried point, degrees. */
    val dir: Double? = null,
)
