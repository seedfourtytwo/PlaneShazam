package systems.montara.flightpointer.geo

import systems.montara.flightpointer.model.Aircraft
import systems.montara.flightpointer.model.IcaoHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AircraftShapeTest {
    private fun shapeOf(typeCode: String?, description: String? = null): AircraftShape =
        AircraftShape.of(Aircraft(hex = IcaoHex("400001"), typeCode = typeCode, typeDescription = description))

    @Test
    fun `airliners and business jets are jets`() {
        assertEquals(AircraftShape.JET, shapeOf("A320"))
        assertEquals(AircraftShape.JET, shapeOf("B77W"))
        assertEquals(AircraftShape.JET, shapeOf("C525"))
    }

    @Test
    fun `turboprops and light singles are propeller aircraft`() {
        assertEquals(AircraftShape.PROPELLER, shapeOf("AT76"))
        assertEquals(AircraftShape.PROPELLER, shapeOf("DH8D"))
        assertEquals(AircraftShape.PROPELLER, shapeOf("C172"))
        assertEquals(AircraftShape.PROPELLER, shapeOf(" pc12 "))
    }

    @Test
    fun `helicopters are helicopters, by code or by description`() {
        assertEquals(AircraftShape.HELICOPTER, shapeOf("EC35"))
        assertEquals(AircraftShape.HELICOPTER, shapeOf("R44"))
        assertEquals(AircraftShape.HELICOPTER, shapeOf(null, "SIKORSKY S-61 Helicopter"))
    }

    @Test
    fun `unknown is a jet`() {
        assertEquals(AircraftShape.JET, shapeOf(null))
        assertEquals(AircraftShape.JET, shapeOf("ZZZZ"))
    }

    @Test
    fun `every helicopter with a known size is drawn as one`() {
        val helicopters = listOf("EC35", "EC45", "EC30", "AS50", "R44", "B06", "A139")
        assertTrue(helicopters.all { it in AircraftSize.LENGTH_METERS_BY_TYPE })
        assertTrue(helicopters.all { shapeOf(it) == AircraftShape.HELICOPTER })
    }

    @Test
    fun `no type is both`() {
        assertEquals(emptySet(), AircraftShape.HELICOPTER_TYPES intersect AircraftShape.PROPELLER_TYPES)
    }
}
