package altocumulus.battery.stats.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryMeasurementTest {
    @Test fun rejectsUnsupportedAndOutOfRangeReadingsBeforeRecording() {
        assertNull(calibratedCurrent(Int.MIN_VALUE, true, true, true))
        assertNull(calibratedCurrent(Int.MAX_VALUE, true, false, false))
        assertNull(powerMilliwatts(4500, null))
        assertNull(powerMilliwatts(0, 600))
        assertNull(powerMilliwatts(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun calibratesValidReadingsWithoutConfusingZeroWithMissingPower() {
        assertEquals(-1800, calibratedCurrent(900000, true, true, true))
        assertEquals(4500, voltageMillivolts(4500))
        assertEquals(4000, voltageMillivolts(4))
        assertEquals(-8100, powerMilliwatts(4500, -1800))
        assertEquals(0, powerMilliwatts(4500, 0))
    }
}
