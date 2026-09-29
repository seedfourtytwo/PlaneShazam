package systems.montara.flightpointer.model

/**
 * The domain model. Terms are defined in CONTEXT.md at the repository root;
 * this file is the code that carries them.
 *
 * Every value here is SI: metres, metres per second, degrees. The feed speaks
 * feet and knots, so conversion happens at the edge, in the parser. Nothing
 * downstream of the parser should ever see a foot.
 */

/** The 24-bit transponder address that uniquely identifies an airframe. */
@JvmInline
value class IcaoHex(val value: String) {
    init {
        require(value.isNotBlank()) { "ICAO hex must not be blank" }
    }

    override fun toString(): String = value
}

/** What the crew transmits for the journey currently being flown, e.g. `BAW117`. */
@JvmInline
value class Callsign(val value: String) {
    init {
        require(value.isNotBlank()) { "callsign must not be blank" }
    }

    override fun toString(): String = value
}

/** A physical airframe. Facts that change rarely. */
data class Aircraft(
    val hex: IcaoHex,
    val registration: String? = null,
    val typeCode: String? = null,
    val typeDescription: String? = null,
)

/**
 * One position report, always from the past.
 *
 * @param altitudeMeters height above mean sea level
 * @param groundSpeedMps speed over the ground
 * @param trackDegrees direction of travel over the ground, from true north.
 *   Not heading: a crosswind separates the two. Null when the feed sent
 *   neither, which is common enough (partial transponder fits, ground
 *   vehicles) that guessing a direction would be wrong often.
 * @param ageSeconds how long ago the report was received
 */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val groundSpeedMps: Double,
    val trackDegrees: Double?,
    val verticalRateMps: Double? = null,
    val ageSeconds: Double,
)

/** An Aircraft, the journey it is flying, and where it last reported being. */
data class Traffic(
    val aircraft: Aircraft,
    val callsign: Callsign?,
    val fix: Fix,
)

/** Where a Flight started and where it is going. Resolved separately, by Callsign. */
data class Route(
    val airline: String? = null,
    val originIata: String? = null,
    val originName: String? = null,
    val destinationIata: String? = null,
    val destinationName: String? = null,
)

/** How much to trust the phone's idea of which way it is pointing. */
enum class OrientationAccuracy { UNRELIABLE, LOW, MEDIUM, HIGH }

/** The user: where they are, and where they are pointing. */
data class Observer(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val azimuthDegrees: Double,
    val elevationDegrees: Double,
    val accuracy: OrientationAccuracy,
)

/** Where something sits in the observer's sky. */
data class SkyPosition(
    val azimuthDegrees: Double,
    val elevationDegrees: Double,
    val slantRangeMeters: Double,
)

/**
 * Traffic placed in the observer's sky, with how far off-centre it is.
 *
 * @param angularSizeArcminutes how big the airframe looks from here, estimated
 *   from its type code and slant range — the number the visibility rule judged
 *   it by, carried out so the UI can say "too small to see with the naked eye"
 *   instead of silently hiding something. `NaN` when it was never estimated,
 *   which a UI should read as "no opinion" and not as "too small".
 */
data class Candidate(
    val traffic: Traffic,
    val sky: SkyPosition,
    val separationDegrees: Double,
    val angularSizeArcminutes: Double = Double.NaN,
)
