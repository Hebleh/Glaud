package app.glaud

import kotlin.test.Test
import kotlin.test.assertEquals

class PowerTest {
    @Test
    fun theComputerSaysWhetherItIsPluggedIn() {
        assertEquals(askComputer(), isOnBattery())
    }
}
