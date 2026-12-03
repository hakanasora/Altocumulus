package altocumulus.battery.stats.objects

import altocumulus.battery.stats.utils.BatteryStatsItem
import altocumulus.battery.stats.utils.HistorySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureWritesTest {
    @Test
    fun failedDisconnectAndReconnectCannotJoinTwoChargingRuns() {
        val writes = CaptureWrites()
        val connect = observation(timestamp = 100, event = 1)
        val disconnect = observation(timestamp = 110, event = 2)
        val reconnect = observation(timestamp = 120, event = 1)
        val nextDisconnect = observation(timestamp = 130, event = 2)

        val opening = checkNotNull(writes.insert(connect) { it.copy(sampleId = 1) })
        assertNull(writes.insert(disconnect) { null })
        assertNull(writes.insert(reconnect) { null })
        val closing = checkNotNull(writes.insert(nextDisconnect) { it.copy(sampleId = 2) })

        assertNotEquals(opening.captureId, closing.captureId)
        assertEquals(nextDisconnect, closing.copy(captureId = nextDisconnect.captureId, sampleId = 0))
        assertTrue(HistorySnapshot.build(listOf(opening, closing), now = 150).sessions.isEmpty())
    }

    @Test
    fun observationsAfterFailureKeepTheirNewCaptureUntilServiceReconnects() {
        val writes = CaptureWrites()
        val missed = observation(timestamp = 100, event = 0)
        assertNull(writes.insert(missed) { null })

        val connect = checkNotNull(writes.insert(observation(timestamp = 110, event = 1)) { it })
        val disconnect = checkNotNull(writes.insert(observation(timestamp = 120, event = 2)) { it })
        val newCapture = observation(timestamp = 130, event = 0).copy(captureId = 43)

        assertNotEquals(missed.captureId, connect.captureId)
        assertEquals(connect.captureId, disconnect.captureId)
        assertEquals(newCapture, writes.insert(newCapture) { it })
    }

    private fun observation(timestamp: Long, event: Int) = BatteryStatsItem(
        timestamp = timestamp,
        batteryPercentage = 50,
        powerConnected = if (event == 1) 1 else 0,
        powerEvent = event,
        captureId = 42,
        elapsedRealtimeMs = timestamp * 1000
    )
}
