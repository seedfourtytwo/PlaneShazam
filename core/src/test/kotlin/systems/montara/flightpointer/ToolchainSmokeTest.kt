package systems.montara.flightpointer

import kotlin.test.Test
import kotlin.test.assertEquals

class ToolchainSmokeTest {
    @Test
    fun `the build runs kotlin tests`() {
        assertEquals(4, 2 + 2)
    }
}
