package systems.montara.flightpointer.net

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.Callsign
import systems.montara.flightpointer.model.Fix
import systems.montara.flightpointer.model.IcaoHex
import systems.montara.flightpointer.model.Traffic
import systems.montara.flightpointer.model.Units

/** The response body could not be understood at all: not JSON, or not an object. */
class TrafficParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Turns an ADSBExchange-v2 body into [Traffic], converting feet and knots to SI
 * on the way through. Nothing downstream of here sees a foot.
 *
 * A single malformed aircraft is dropped, never propagated: a feed carrying
 * thirty good aircraft and one broken one is worth thirty aircraft, not an error
 * screen. Only a body that cannot be read at all throws.
 */
object AdsbTrafficParser {

    /** Positions older than this are not worth pointing at; the aircraft has moved on. */
    const val MAX_POSITION_AGE_SECONDS: Double = 30.0

    /** @throws TrafficParseException if [body] is not a JSON object. */
    fun parse(body: String): List<Traffic> {
        val root = try {
            adsbJson.parseToJsonElement(body) as? JsonObject
        } catch (e: Exception) {
            throw TrafficParseException("unreadable ADSBExchange-v2 body", e)
        } ?: throw TrafficParseException("ADSBExchange-v2 body is not a JSON object")

        // The array is `ac` on both providers today; the v2 shape is also
        // published with the key `aircraft`, so accept either.
        val entries = (root["ac"] ?: root["aircraft"]) as? JsonArray ?: return emptyList()

        // Decoded one at a time on purpose: a single unreadable aircraft must
        // not cost us the other thirty.
        return entries.mapNotNull { element ->
            val dto = try {
                adsbJson.decodeFromJsonElement(AdsbAircraftDto.serializer(), element)
            } catch (_: Exception) {
                null
            }
            dto?.let(::toTrafficOrNull)
        }
    }

    /**
     * @return the aircraft as [Traffic], or `null` if it is not something the
     *   user could be pointing at (on the ground, position unknown, or stale).
     */
    internal fun toTrafficOrNull(dto: AdsbAircraftDto): Traffic? {
        // `alt_baro` is the string "ground" for aircraft that are not airborne.
        // Any non-numeric string means the same thing: not in the air, skip it.
        val altBaroFeet = when (val raw = dto.altBaro) {
            null -> null
            is JsonPrimitive -> raw.doubleOrNull ?: return null
            else -> return null
        }

        val hex = dto.hex?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val latitude = dto.lat ?: return null
        val longitude = dto.lon ?: return null

        // Geometric altitude is height above the ellipsoid — what you actually
        // see. Barometric altitude is a pressure reading and drifts with weather.
        val altitudeFeet = dto.altGeom ?: altBaroFeet ?: return null
        if (altitudeFeet <= 0.0) return null

        val ageSeconds = dto.seenPos ?: 0.0
        if (ageSeconds > MAX_POSITION_AGE_SECONDS) return null

        val verticalRateFpm = dto.geomRate ?: dto.baroRate

        return Traffic(
            aircraft = Aircraft(
                hex = IcaoHex(hex),
                registration = dto.r?.trim()?.takeIf { it.isNotBlank() },
                typeCode = dto.t?.trim()?.takeIf { it.isNotBlank() },
                typeDescription = dto.desc?.trim()?.takeIf { it.isNotBlank() },
            ),
            callsign = dto.flight?.trim()?.takeIf { it.isNotBlank() }?.let(::Callsign),
            fix = Fix(
                latitude = latitude,
                longitude = longitude,
                altitudeMeters = Units.feetToMeters(altitudeFeet),
                groundSpeedMps = Units.knotsToMps(dto.gs ?: 0.0),
                // Track is what we want; mag_heading is the nose direction and is
                // a few degrees out in a crosswind, but it is far better than
                // nothing. With neither, 0 is used: the aircraft is still worth
                // showing — position and altitude are what place the bubble in
                // the sky, and only the direction arrow is wrong.
                trackDegrees = dto.track ?: dto.magHeading ?: 0.0,
                verticalRateMps = verticalRateFpm?.let(Units::feetPerMinuteToMps),
                ageSeconds = ageSeconds,
            ),
        )
    }
}
