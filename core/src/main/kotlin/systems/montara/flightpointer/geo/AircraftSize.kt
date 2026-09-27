package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft

/**
 * How long an airframe is, in metres, from whatever the feed managed to tell us
 * about it.
 *
 * This exists for one reason: [Visibility] decides whether a person could see an
 * aircraft from how big it looks, and that needs a size. Length rather than
 * wingspan because length is published for every type, and because an aircraft
 * seen from the ground is usually somewhere between the two.
 *
 * Three sources, in order of how much they are worth:
 *
 * 1. the ICAO type designator ([LENGTH_METERS_BY_TYPE]) — an actual answer;
 * 2. the ADS-B emitter category ([LENGTH_METERS_BY_EMITTER_CATEGORY]) — a weight
 *    bracket, so only a guess at the small end of that bracket;
 * 3. [DEFAULT_LENGTH_METERS] — no information at all.
 *
 * Every figure below is an overall length taken from the manufacturer's
 * specification or the type's Wikipedia specification table, with the full type
 * name beside it so it can be checked. Nothing here is interpolated or guessed:
 * a type that could not be looked up is absent, and absent means the default.
 *
 * Coverage is what actually flies over Europe, not everything ever built. An
 * absent type is not a bug, it is the default doing its job.
 *
 * Helicopters are the one awkward case, because two different lengths are
 * published for them: fuselage only, and overall with the main rotor turning.
 * The fuselage figure is used here. The rotor disc is wider than the fuselage is
 * long, but it is thin blades moving fast, and what a person actually picks out
 * against the sky is the solid body — so the fuselage is both the honest figure
 * and the conservative one.
 *
 * Mind the trap when adding one: rotors-turning lengths run 2 to 3 m longer, and
 * an EC135's fuselage length happens to equal its rotor diameter, so a source
 * printing a bare "length" can be either. Check which one it is.
 */
object AircraftSize {
    /**
     * Length assumed when the type is unknown, in metres.
     *
     * A deliberate under-estimate. Getting this too large recreates the bug this
     * rule was written for — a bubble on a speck nobody can see, which costs
     * trust in every other bubble — whereas getting it too small only hides
     * something, and the far commoner case for a missing or unrecognised type
     * code is general aviation and business jets, not airliners. 12 m is a large
     * single or a light business jet (a Citation CJ1 is 13.0 m), smaller than
     * every airliner in the table, and puts the cut-off for an unknown aircraft
     * at roughly 21 km.
     */
    const val DEFAULT_LENGTH_METERS: Double = 12.0

    /** Overall length in metres by ICAO type designator (ICAO Doc 8643 codes). */
    val LENGTH_METERS_BY_TYPE: Map<String, Double> = mapOf(
        // --- Boeing 737 family ---
        "B733" to 33.40, // Boeing 737-300
        "B734" to 36.45, // Boeing 737-400
        "B735" to 31.01, // Boeing 737-500
        "B737" to 33.63, // Boeing 737-700
        "B738" to 39.47, // Boeing 737-800
        "B739" to 42.11, // Boeing 737-900
        "B37M" to 35.56, // Boeing 737 MAX 7
        "B38M" to 39.47, // Boeing 737 MAX 8
        "B39M" to 42.16, // Boeing 737 MAX 9

        // --- Airbus A320 family ---
        "A318" to 31.44, // Airbus A318
        "A319" to 33.84, // Airbus A319
        "A320" to 37.57, // Airbus A320
        "A321" to 44.51, // Airbus A321
        "A19N" to 33.84, // Airbus A319neo
        "A20N" to 37.57, // Airbus A320neo
        "A21N" to 44.51, // Airbus A321neo

        // --- Airbus A220 ---
        "BCS1" to 35.00, // Airbus A220-100
        "BCS3" to 38.71, // Airbus A220-300

        // --- Widebodies ---
        "A332" to 58.82, // Airbus A330-200
        "A333" to 63.66, // Airbus A330-300
        "A339" to 63.69, // Airbus A330-900neo
        "A359" to 66.80, // Airbus A350-900
        "A35K" to 73.78, // Airbus A350-1000
        "A388" to 72.72, // Airbus A380-800
        "B752" to 47.32, // Boeing 757-200
        "B763" to 54.94, // Boeing 767-300
        "B772" to 63.73, // Boeing 777-200
        "B77L" to 63.73, // Boeing 777-200LR
        "B77W" to 73.86, // Boeing 777-300ER
        "B788" to 56.72, // Boeing 787-8
        "B789" to 62.81, // Boeing 787-9
        "B78X" to 68.28, // Boeing 787-10
        "B744" to 70.66, // Boeing 747-400
        "B748" to 76.25, // Boeing 747-8

        // --- Regional jets and turboprops ---
        "E170" to 29.90, // Embraer E170
        "E175" to 31.68, // Embraer E175
        "E190" to 36.24, // Embraer E190
        "E195" to 38.65, // Embraer E195
        "E290" to 36.24, // Embraer E190-E2
        "E295" to 41.50, // Embraer E195-E2
        "CRJ2" to 26.77, // Bombardier CRJ200
        "CRJ7" to 32.33, // Bombardier CRJ700
        "CRJ9" to 36.24, // Bombardier CRJ900
        "CRJX" to 39.14, // Bombardier CRJ1000
        "AT43" to 22.67, // ATR 42-300
        "AT45" to 22.67, // ATR 42-500
        "AT72" to 27.17, // ATR 72
        "AT75" to 27.17, // ATR 72-500
        "AT76" to 27.17, // ATR 72-600
        "DH8A" to 22.25, // De Havilland Canada Dash 8-100
        "DH8C" to 25.68, // De Havilland Canada Dash 8-300
        "DH8D" to 32.83, // De Havilland Canada Dash 8 Q400

        // --- Business jets ---
        "C525" to 12.98, // Cessna 525 CitationJet / Citation CJ1
        "C25A" to 14.53, // Cessna 525A Citation CJ2
        "C25B" to 15.60, // Cessna 525B Citation CJ3
        "C25C" to 16.26, // Cessna 525C Citation CJ4
        "C56X" to 15.79, // Cessna 560XL Citation Excel (the later XLS+ is 0.2 m longer)
        "C68A" to 18.97, // Cessna 680A Citation Latitude
        "C750" to 22.04, // Cessna 750 Citation X
        "E50P" to 12.82, // Embraer Phenom 100
        "E55P" to 15.64, // Embraer Phenom 300
        "LJ35" to 14.83, // Learjet 35
        "LJ45" to 17.68, // Learjet 45
        "LJ60" to 17.88, // Learjet 60
        "CL60" to 20.85, // Bombardier Challenger 604 / 605
        "GLEX" to 30.30, // Bombardier Global Express / Global 6000
        "GL7T" to 33.83, // Bombardier Global 7500
        "F2TH" to 20.23, // Dassault Falcon 2000
        "F900" to 20.21, // Dassault Falcon 900
        "FA7X" to 23.38, // Dassault Falcon 7X
        "FA50" to 18.52, // Dassault Falcon 50
        "GLF4" to 26.92, // Gulfstream IV
        "GLF5" to 29.40, // Gulfstream V
        "GLF6" to 30.41, // Gulfstream G650
        "G280" to 20.37, // Gulfstream G280
        "PC12" to 14.40, // Pilatus PC-12
        "TBM9" to 10.74, // Daher TBM 900 series

        // --- General aviation singles ---
        "C152" to 7.34, // Cessna 152
        "C172" to 8.28, // Cessna 172 Skyhawk
        "C182" to 8.84, // Cessna 182 Skylane
        "P28A" to 7.25, // Piper PA-28-161 Warrior
        "PA28" to 7.10, // Piper PA-28-140 Cherokee (shortest of the family)
        "DA40" to 8.06, // Diamond DA40
        "SR22" to 7.92, // Cirrus SR22

        // --- Helicopters: fuselage length, excluding the rotors (see KDoc) ---
        "EC35" to 10.20, // Airbus H135 / Eurocopter EC135
        "EC45" to 10.19, // Airbus H145 / Eurocopter EC145 (BK117 C-2)
        "EC30" to 10.68, // Airbus H130 / Eurocopter EC130
        "AS50" to 10.93, // Airbus AS350 Écureuil
        "R44" to 8.97, // Robinson R44
        "B06" to 9.50, // Bell 206 JetRanger
        "A139" to 13.77, // Leonardo AW139
    )

    /**
     * A length bracket from the ADS-B emitter category, for when the type code is
     * missing or unrecognised.
     *
     * The categories are weight classes, not sizes, so each entry is the length
     * of a real type near the **small** end of its bracket: guessing small hides
     * an aircraft, guessing large draws a bubble on nothing, and the second is
     * the worse failure.
     *
     * Only the categories with a meaningful bracket and a sourced anchor are
     * here. A0 (no information), A6 (high performance — military fast jets, none
     * of which are in the table), B1–B7 (gliders, balloons, parachutists,
     * ultralights, UAVs, spacecraft) all fall through to
     * [DEFAULT_LENGTH_METERS]; there is no honest number for them here.
     *
     * Note that nothing populates this today: the feed sends the category as
     * `category`, but [systems.montara.flightpointer.net.AdsbTrafficParser] does
     * not keep it and [Aircraft] has no field for it. This is where it plugs in
     * when it does.
     */
    val LENGTH_METERS_BY_EMITTER_CATEGORY: Map<String, Double> = mapOf(
        // A1, light: under 7 t. A Cessna 172 is the archetype.
        "A1" to byType("C172"),
        // A2, small: 7 to 34 t. A CitationJet sits at the bottom of it.
        "A2" to byType("C525"),
        // A3, large: 34 to 136 t. The shortest narrowbody airliner in service.
        "A3" to byType("B735"),
        // A4, high vortex large: the category exists for one aircraft.
        "A4" to byType("B752"),
        // A5, heavy: over 136 t. The shortest widebody in the table.
        "A5" to byType("B763"),
        // A7, rotorcraft: a light twin helicopter.
        "A7" to byType("EC35"),
    )

    /** The length of [aircraft], from its type code or the default. */
    fun lengthMeters(aircraft: Aircraft): Double = lengthMeters(aircraft.typeCode)

    /**
     * The best length available, in metres, preferring [typeCode] over
     * [emitterCategory] and falling back to [DEFAULT_LENGTH_METERS].
     *
     * Type codes arrive from the feed with inconsistent case and the odd space,
     * so they are trimmed and upper-cased before lookup.
     */
    fun lengthMeters(typeCode: String?, emitterCategory: String? = null): Double {
        typeCode?.trim()?.uppercase()?.let { code -> LENGTH_METERS_BY_TYPE[code]?.let { return it } }
        emitterCategory?.trim()?.uppercase()?.let { cat ->
            LENGTH_METERS_BY_EMITTER_CATEGORY[cat]?.let { return it }
        }
        return DEFAULT_LENGTH_METERS
    }

    private fun byType(code: String): Double = LENGTH_METERS_BY_TYPE.getValue(code)
}
