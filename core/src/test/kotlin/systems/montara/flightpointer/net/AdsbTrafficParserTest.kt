package systems.montara.flightpointer.net

import systems.montara.flightpointer.model.Units
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Rule-by-rule tests for the ADSBExchange-v2 parser, plus the real captured
 * bodies from adsb.fi and adsb.lol so a provider shape change shows up here.
 */
class AdsbTrafficParserTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/fixtures/$name")) { "missing fixture $name" }
            .use { it.readBytes().decodeToString() }

    /** One aircraft, so a single rule can be exercised in isolation. */
    private fun oneAircraft(entry: String): String = """{"ac":[$entry],"total":1}"""

    // ---- real bodies -------------------------------------------------------

    @Test
    fun `parses the real adsb_fi body`() {
        val traffic = AdsbTrafficParser.parse(fixture("adsbfi_heathrow.json"))

        // 75 aircraft in the capture, 42 of them on the ground and some stale.
        assertEquals(33, traffic.size)
        assertTrue(traffic.all { it.fix.altitudeMeters > 0.0 })
        assertTrue(traffic.all { it.aircraft.hex.value.isNotBlank() })
        assertTrue(traffic.all { it.fix.ageSeconds <= AdsbTrafficParser.MAX_POSITION_AGE_SECONDS })

        val aca = traffic.single { it.aircraft.hex.value == "c01753" }
        assertEquals("ACA872", aca.callsign?.value)
        assertEquals("C-FIVQ", aca.aircraft.registration)
        assertEquals("B77W", aca.aircraft.typeCode)
        assertEquals("BOEING 777-300ER", aca.aircraft.typeDescription)
        // alt_geom 37325 ft wins over alt_baro 36000 ft.
        assertEquals(Units.feetToMeters(37325.0), aca.fix.altitudeMeters, 1e-6)
        assertEquals(Units.knotsToMps(529.5), aca.fix.groundSpeedMps, 1e-6)
        assertEquals(142.13, assertNotNull(aca.fix.trackDegrees), 1e-9)
    }

    @Test
    fun `parses the real adsb_lol body`() {
        val traffic = AdsbTrafficParser.parse(fixture("adsblol_heathrow.json"))

        assertEquals(31, traffic.size)
        assertTrue(traffic.all { it.fix.altitudeMeters > 0.0 })
        // adsb.lol omits `desc`, so type description is simply absent.
        assertTrue(traffic.all { it.aircraft.typeDescription == null })
    }

    @Test
    fun `empty mid-ocean body yields no traffic`() {
        assertEquals(emptyList(), AdsbTrafficParser.parse(fixture("adsbfi_empty_ocean.json")))
    }

    // ---- exclusion rules ---------------------------------------------------

    @Test
    fun `aircraft with alt_baro of the string ground is excluded`() {
        val body = oneAircraft(
            """{"hex":"42592e","alt_baro":"ground","gs":0.0,"lat":51.28,"lon":-0.77,"seen_pos":1.0}""",
        )
        assertEquals(emptyList(), AdsbTrafficParser.parse(body))
    }

    @Test
    fun `ground aircraft is excluded even when a geometric altitude is present`() {
        val body = oneAircraft(
            """{"hex":"42592e","alt_baro":"ground","alt_geom":75,"gs":12.0,"lat":51.28,"lon":-0.77}""",
        )
        assertEquals(emptyList(), AdsbTrafficParser.parse(body))
    }

    @Test
    fun `missing latitude or longitude is excluded`() {
        val noLat = oneAircraft("""{"hex":"aaa111","alt_baro":12000,"gs":300.0,"lon":-0.4}""")
        val noLon = oneAircraft("""{"hex":"aaa111","alt_baro":12000,"gs":300.0,"lat":51.4}""")
        assertEquals(emptyList(), AdsbTrafficParser.parse(noLat))
        assertEquals(emptyList(), AdsbTrafficParser.parse(noLon))
    }

    @Test
    fun `altitude at or below zero is excluded`() {
        val zero = oneAircraft("""{"hex":"aaa111","alt_baro":0,"gs":5.0,"lat":51.4,"lon":-0.4}""")
        val negative = oneAircraft("""{"hex":"aaa111","alt_baro":-75,"gs":5.0,"lat":51.4,"lon":-0.4}""")
        assertEquals(emptyList(), AdsbTrafficParser.parse(zero))
        assertEquals(emptyList(), AdsbTrafficParser.parse(negative))
    }

    @Test
    fun `no altitude at all is excluded`() {
        val body = oneAircraft("""{"hex":"aaa111","gs":300.0,"track":10.0,"lat":51.4,"lon":-0.4}""")
        assertEquals(emptyList(), AdsbTrafficParser.parse(body))
    }

    @Test
    fun `position older than thirty seconds is excluded but exactly thirty is kept`() {
        fun bodyWithAge(age: String) = oneAircraft(
            """{"hex":"aaa111","alt_baro":9000,"gs":280.0,"track":20.0,"lat":51.2,"lon":-0.6,"seen_pos":$age}""",
        )
        assertEquals(emptyList(), AdsbTrafficParser.parse(bodyWithAge("30.001")))
        assertEquals(1, AdsbTrafficParser.parse(bodyWithAge("30.0")).size)
        // seen_pos absent: nothing says it is stale, so it is kept with age 0.
        val noAge = oneAircraft("""{"hex":"aaa111","alt_baro":9000,"gs":280.0,"lat":51.2,"lon":-0.6}""")
        assertEquals(0.0, AdsbTrafficParser.parse(noAge).single().fix.ageSeconds)
    }

    @Test
    fun `blank hex is excluded`() {
        val noHex = oneAircraft("""{"alt_baro":9000,"gs":280.0,"lat":51.2,"lon":-0.6}""")
        val blankHex = oneAircraft("""{"hex":"  ","alt_baro":9000,"gs":280.0,"lat":51.2,"lon":-0.6}""")
        assertEquals(emptyList(), AdsbTrafficParser.parse(noHex))
        assertEquals(emptyList(), AdsbTrafficParser.parse(blankHex))
    }

    // ---- unit conversion ---------------------------------------------------

    @Test
    fun `geometric altitude wins over barometric and feet become metres`() {
        val body = oneAircraft(
            """{"hex":"aaa111","alt_baro":36000,"alt_geom":37325,"gs":100.0,"lat":51.2,"lon":-0.6}""",
        )
        assertEquals(11376.66, AdsbTrafficParser.parse(body).single().fix.altitudeMeters, 1e-6)
    }

    @Test
    fun `barometric altitude is used when geometric is absent`() {
        val body = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""")
        assertEquals(3048.0, AdsbTrafficParser.parse(body).single().fix.altitudeMeters, 1e-6)
    }

    @Test
    fun `ground speed in knots becomes metres per second`() {
        val body = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"gs":529.5,"lat":51.2,"lon":-0.6}""")
        assertEquals(272.398098, AdsbTrafficParser.parse(body).single().fix.groundSpeedMps, 1e-6)
    }

    @Test
    fun `missing ground speed becomes zero`() {
        val body = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"lat":51.2,"lon":-0.6}""")
        assertEquals(0.0, AdsbTrafficParser.parse(body).single().fix.groundSpeedMps)
    }

    @Test
    fun `vertical rate in feet per minute becomes metres per second and geometric wins`() {
        val both = oneAircraft(
            """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6,"baro_rate":1800,"geom_rate":1920}""",
        )
        assertEquals(Units.feetPerMinuteToMps(1920.0), AdsbTrafficParser.parse(both).single().fix.verticalRateMps)

        val baroOnly = oneAircraft(
            """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6,"baro_rate":-1280}""",
        )
        assertEquals(Units.feetPerMinuteToMps(-1280.0), AdsbTrafficParser.parse(baroOnly).single().fix.verticalRateMps)

        val neither = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""")
        assertNull(AdsbTrafficParser.parse(neither).single().fix.verticalRateMps)
    }

    // ---- track and callsign ------------------------------------------------

    @Test
    fun `track is preferred over mag_heading`() {
        val body = oneAircraft(
            """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6,"track":142.13,"mag_heading":147.83}""",
        )
        assertEquals(142.13, assertNotNull(AdsbTrafficParser.parse(body).single().fix.trackDegrees), 1e-9)
    }

    @Test
    fun `track falls back to mag_heading`() {
        val body = oneAircraft(
            """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6,"mag_heading":88.5}""",
        )
        assertEquals(88.5, assertNotNull(AdsbTrafficParser.parse(body).single().fix.trackDegrees), 1e-9)
    }

    @Test
    fun `aircraft with neither track nor mag_heading is kept with no track, not north`() {
        val body = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""")
        assertNull(AdsbTrafficParser.parse(body).single().fix.trackDegrees)
    }

    @Test
    fun `callsign is trimmed and blank becomes null`() {
        val padded = oneAircraft(
            """{"hex":"aaa111","flight":"BAW117  ","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""",
        )
        assertEquals("BAW117", AdsbTrafficParser.parse(padded).single().callsign?.value)

        val blank = oneAircraft(
            """{"hex":"aaa111","flight":"   ","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""",
        )
        assertNull(AdsbTrafficParser.parse(blank).single().callsign)

        val absent = oneAircraft("""{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}""")
        assertNull(AdsbTrafficParser.parse(absent).single().callsign)
    }

    // ---- resilience --------------------------------------------------------

    @Test
    fun `one corrupt entry does not lose the rest of the list`() {
        val traffic = AdsbTrafficParser.parse(fixture("adsb_edge_cases.json"))

        assertEquals(
            listOf("good001", "good002", "notrack", "good003"),
            traffic.map { it.aircraft.hex.value },
        )
        assertEquals("BAW117", traffic.first().callsign?.value)
        assertNull(traffic[1].callsign)
    }

    @Test
    fun `aircraft array is read from either ac or aircraft`() {
        val entry = """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6}"""
        assertEquals(1, AdsbTrafficParser.parse("""{"ac":[$entry]}""").size)
        assertEquals(1, AdsbTrafficParser.parse("""{"aircraft":[$entry]}""").size)
    }

    @Test
    fun `unknown fields are ignored`() {
        val body = oneAircraft(
            """{"hex":"aaa111","alt_baro":10000,"gs":100.0,"lat":51.2,"lon":-0.6,"nav_modes":["autopilot"],"mlat":[],"brand_new_field":{"a":1}}""",
        )
        assertNotNull(AdsbTrafficParser.parse(body).single())
    }

    @Test
    fun `a body with no aircraft array parses as empty rather than throwing`() {
        assertEquals(emptyList(), AdsbTrafficParser.parse("""{"msg":"No error","total":0}"""))
    }

    @Test
    fun `an unusable body throws so the caller can report a provider error`() {
        assertFailsWith<TrafficParseException> { AdsbTrafficParser.parse("<html>502 Bad Gateway</html>") }
        assertFailsWith<TrafficParseException> { AdsbTrafficParser.parse("") }
        assertFailsWith<TrafficParseException> { AdsbTrafficParser.parse("""["not","an","object"]""") }
    }
}
