package altocumulus.battery.stats.utils

// Existing SQLite files store batteryPower in a NOT NULL integer column.
internal const val UNAVAILABLE_POWER_MW = Int.MIN_VALUE

data class BatteryStatsItem(
    var timestamp: Long = 0,
    var packageName: String = "",
    var batteryStatus: Int = 0,
    var batteryPercentage: Int = 0,
    var batteryPower: Int = 0,
    var batteryTemperature: Int = 0,
    var networkType: Int = 0,
    var powerConnected: Int = -1,
    var powerEvent: Int = 0,
    var captureId: Long = 0,
    var pluggedType: Int = 0,
    val sampleId: Long = 0,
    val elapsedRealtimeMs: Long? = null,
    val bootCount: Int? = null
) {
    internal val measuredPower: Int? get() = batteryPower.takeUnless { it == UNAVAILABLE_POWER_MW }

    fun millisSince(previous: BatteryStatsItem): Long =
        sampleIntervalMs(previous.timestamp, previous.captureId, previous.elapsedRealtimeMs,
            timestamp, captureId, elapsedRealtimeMs)

    fun secondsSince(previous: BatteryStatsItem): Long = millisSince(previous) / 1000
}

internal fun sampleIntervalMs(
    start: Long, startCapture: Long, startElapsed: Long?,
    end: Long, endCapture: Long, endElapsed: Long?
): Long = if (startCapture == endCapture && startElapsed != null && endElapsed != null) {
    endElapsed - startElapsed
} else {
    (end - start) * 1000
}
