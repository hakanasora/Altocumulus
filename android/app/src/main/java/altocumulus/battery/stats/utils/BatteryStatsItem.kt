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
            timestamp, captureId, elapsedRealtimeMs, previous.bootCount, bootCount)

    fun secondsSince(previous: BatteryStatsItem): Long = millisSince(previous) / 1000
}

internal fun sameMonotonicClock(
    firstCapture: Long,
    firstBoot: Int?,
    secondCapture: Long,
    secondBoot: Int?
): Boolean = firstCapture == secondCapture || (firstBoot != null && firstBoot == secondBoot)

internal fun isActiveChargingValues(
    connected: Int,
    status: Int,
    powerEvent: Int
): Boolean = connected != 0 && powerEvent != 2 &&
    (status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
        status == android.os.BatteryManager.BATTERY_STATUS_FULL)

internal fun isDischargeStandbyRunPair(
    prevPkg: String,
    prevConnected: Int,
    prevStatus: Int,
    prevPowerEvent: Int,
    prevPercentage: Int,
    prevCapture: Long,
    prevBoot: Int?,
    nextPkg: String,
    nextConnected: Int,
    nextStatus: Int,
    nextPowerEvent: Int,
    nextPercentage: Int,
    nextCapture: Long,
    nextBoot: Int?,
    intervalMs: Long
): Boolean {
    if (intervalMs !in 0L..(STANDBY_GAP_SECONDS * 1000)) return false
    if (!sameMonotonicClock(prevCapture, prevBoot, nextCapture, nextBoot)) return false
    if (prevPercentage !in 0..100 || nextPercentage !in 0..100) return false
    if (nextPercentage > prevPercentage + 1) return false
    if (isActiveChargingValues(prevConnected, prevStatus, prevPowerEvent) ||
        isActiveChargingValues(nextConnected, nextStatus, nextPowerEvent)
    ) return false
    return prevPkg == "standby" || nextPkg == "standby"
}

internal fun sampleIntervalMs(
    start: Long, startCapture: Long, startElapsed: Long?,
    end: Long, endCapture: Long, endElapsed: Long?,
    startBoot: Int? = null, endBoot: Int? = null
): Long = if (
    sameMonotonicClock(startCapture, startBoot, endCapture, endBoot) &&
    startElapsed != null && endElapsed != null && endElapsed >= startElapsed
) {
    endElapsed - startElapsed
} else {
    (end - start) * 1000
}
