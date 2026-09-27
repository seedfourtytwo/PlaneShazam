package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.IcaoHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AircraftSizeTest {
    private fun aircraft(typeCode: String?): Aircraft =
        Aircraft(hex = IcaoHex("400001"), typeCode = typeCode)

    @Test
    fun `the types the field test turned on are in the table at their published lengths`() {
        // The three figures the angular-size rule is calibrated against. If one of
        // these is wrong the cut-off is wrong, so they are pinned here.
        assertEquals(12.98, AircraftSize.lengthMeters(aircraft("C525")))
        assertEquals(37.57, AircraftSize.lengthMeters(aircraft("A320")))
        assertEquals(72.72, AircraftSize.lengthMeters(aircraft("A388")))
    }

    @Test
    fun `type codes are matched whatever case and padding the feed sends`() {
        assertEquals(
            AircraftSize.lengthMeters(aircraft("B738")),
            AircraftSize.lengthMeters(aircraft(" b738 ")),
        )
    }

    @Test
    fun `an unknown or missing type code falls back to the documented default`() {
        assertEquals(AircraftSize.DEFAULT_LENGTH_METERS, AircraftSize.lengthMeters(aircraft(null)))
        assertEquals(AircraftSize.DEFAULT_LENGTH_METERS, AircraftSize.lengthMeters(aircraft("ZZZZ")))
        assertEquals(AircraftSize.DEFAULT_LENGTH_METERS, AircraftSize.lengthMeters(aircraft("")))
    }

    @Test
    fun `the default is smaller than every airliner so an unknown under-claims rather than over-claims`() {
        assertTrue(
            AircraftSize.DEFAULT_LENGTH_METERS < AircraftSize.lengthMeters(aircraft("A319")),
            "the default must not be large enough to claim an unknown speck is visible",
        )
    }

    @Test
    fun `the emitter category brackets an unknown type code`() {
        // A3 is "large" — 34 to 136 t — so a narrowbody airliner, bracketed at the
        // small end of that range.
        val large = AircraftSize.lengthMeters(typeCode = null, emitterCategory = "A3")
        assertEquals(AircraftSize.lengthMeters(aircraft("B735")), large)
        // A7 is rotorcraft, and a helicopter is far shorter than an airliner.
        assertTrue(AircraftSize.lengthMeters(typeCode = null, emitterCategory = "A7") < large)
        assertEquals(
            AircraftSize.DEFAULT_LENGTH_METERS,
            AircraftSize.lengthMeters(typeCode = null, emitterCategory = "A0"),
        )
    }

    @Test
    fun `a known type code beats the emitter category`() {
        // A Citation reports A2 "small"; the type code is the better answer and wins.
        assertEquals(12.98, AircraftSize.lengthMeters(typeCode = "C525", emitterCategory = "A2"))
    }

    @Test
    fun `every length in the table is a plausible aircraft`() {
        AircraftSize.LENGTH_METERS_BY_TYPE.forEach { (type, length) ->
            assertTrue(length in 5.0..90.0, "$type has an implausible length of $length m")
        }
        AircraftSize.LENGTH_METERS_BY_TYPE.keys.forEach { type ->
            assertEquals(type.uppercase(), type, "type codes must be stored uppercase")
            assertTrue(type.length in 2..4, "$type is not an ICAO type designator")
        }
    }
}
