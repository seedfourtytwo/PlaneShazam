package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft

/**
 * Which outline to draw over an aircraft on the camera: a cartoon of its broad
 * layout, not a picture of the type.
 *
 * Three shapes because three is what can be told apart at thumbnail size and
 * what actually differs in the sky: swept wings, straight wings and a rotor.
 * A 737 and a Citation are both [JET] — at 30 dp the difference is not worth
 * drawing, and the readout already names the type.
 *
 * Anything unrecognised is a [JET]. That is the commonest thing overhead by far,
 * and the shape only has to say "an aeroplane, pointing this way".
 */
enum class AircraftShape {
    JET,
    PROPELLER,
    HELICOPTER,
    ;

    companion object {
        /** The shape for [aircraft], from its ICAO type designator. */
        fun of(aircraft: Aircraft): AircraftShape {
            val code = aircraft.typeCode?.trim()?.uppercase()
            return when {
                code != null && code in HELICOPTER_TYPES -> HELICOPTER
                code != null && code in PROPELLER_TYPES -> PROPELLER
                // The feed's free-text description, for the types not listed.
                aircraft.typeDescription?.contains("helicopter", ignoreCase = true) == true -> HELICOPTER
                else -> JET
            }
        }

        /** Rotorcraft: the [AircraftSize] helicopters, and the other common ones over Europe. */
        val HELICOPTER_TYPES: Set<String> = setOf(
            "EC35", "EC45", "EC30", "EC20", "EC55", "EC75", "AS50", "AS55", "AS65", "AS32", "H160",
            "R22", "R44", "R66", "B06", "B407", "B429", "A109", "A119", "A139", "A169", "A189",
            "S76", "S92", "NH90", "EH10", "MI8", "B505",
        )

        /** Straight-winged propeller aircraft: turboprops and light singles and twins. */
        val PROPELLER_TYPES: Set<String> = setOf(
            // Regional turboprops
            "AT43", "AT45", "AT46", "AT72", "AT75", "AT76", "DH8A", "DH8B", "DH8C", "DH8D",
            "SF34", "JS41", "D328", "DHC6", "B350", "BE20", "PC12", "TBM7", "TBM8", "TBM9", "C208",
            // Military transports
            "C130", "A400", "C160",
            // Light singles and twins
            "C150", "C152", "C170", "C172", "C177", "C182", "C206", "C210", "P28A", "P28B", "P28R",
            "PA28", "PA32", "PA34", "PA44", "PA46", "BE35", "BE36", "BE58", "DA40", "DA42", "DA62",
            "SR20", "SR22", "DR40", "TB20", "M20P", "P208",
        )
    }
}
