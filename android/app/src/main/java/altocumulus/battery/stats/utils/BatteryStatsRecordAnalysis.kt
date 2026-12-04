package altocumulus.battery.stats.utils

import android.os.BatteryManager
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal typealias DataPointList = List<Pair<Float, Float?>>
internal typealias DataPointMutableList = MutableList<Pair<Float, Float?>>

private fun DataPointMutableList.markGap(x: Float) {
    if (lastOrNull()?.second != null) add(x to null)
}

internal const val MIN_CHARGING_SESSION_PERCENTAGE = 10
private const val MAX_RECORD_GAP_SECONDS = 120L
private const val EXPECTED_SCREEN_ON_RECORD_INTERVAL_SECONDS = 2L
private const val MAX_CONTINUOUS_SCREEN_ON_GAP_SECONDS = 5L
private const val REMAINING_TIME_LOOKBACK_SECONDS = 24L * 3600L
private const val MAX_REMAINING_TIME_SAMPLE_DROP_PERCENTAGE = 20
private const val MIN_REMAINING_TIME_SCREEN_ON_DURATION_SECONDS = 60L
private const val BATTERY_NOMINAL_VOLTAGE = 3.85
private const val SECONDS_PER_HOUR = 3600.0

internal fun batterySessionKindFor(batteryStatus: Int): SessionKind =
    when (batteryStatus) {
        BatteryManager.BATTERY_STATUS_CHARGING,
        BatteryManager.BATTERY_STATUS_FULL -> SessionKind.CHARGING
        else -> SessionKind.DISCHARGING
    }

internal fun BatteryStatsItem.isActiveChargingSample(): Boolean =
    batteryPercentage in 0..100 && batterySessionKindFor(batteryStatus) == SessionKind.CHARGING &&
        powerConnected != 0 && powerEvent != 2

internal fun BatteryStatsItem.isChargingSample(): Boolean =
    batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING && isActiveChargingSample()

internal fun BatteryStatsItem.sameMonotonicClock(other: BatteryStatsItem): Boolean =
    altocumulus.battery.stats.utils.sameMonotonicClock(captureId, bootCount, other.captureId, other.bootCount)

internal fun BatteryStatsItem.isInContinuousRunWith(next: BatteryStatsItem): Boolean =
    captureId == next.captureId && next.millisSince(this) in 0L..(HISTORY_GAP_SECONDS * 1000)

internal fun BatteryStatsItem.isInDischargePlotOrStandbyRunWith(next: BatteryStatsItem): Boolean {
    if (isInContinuousRunWith(next)) return true
    val intervalMs = next.millisSince(this)
    if (sameMonotonicClock(next) && intervalMs in 0L..(HISTORY_GAP_SECONDS * 1000) &&
        !isActiveChargingSample() && !next.isActiveChargingSample() &&
        batteryPercentage in 0..100 && next.batteryPercentage in 0..100
    ) {
        return true
    }
    return isDischargeStandbyRunPair(
        prevPkg = packageName,
        prevConnected = powerConnected,
        prevStatus = batteryStatus,
        prevPowerEvent = powerEvent,
        prevPercentage = batteryPercentage,
        prevCapture = captureId,
        prevBoot = bootCount,
        nextPkg = next.packageName,
        nextConnected = next.powerConnected,
        nextStatus = next.batteryStatus,
        nextPowerEvent = next.powerEvent,
        nextPercentage = next.batteryPercentage,
        nextCapture = next.captureId,
        nextBoot = next.bootCount,
        intervalMs = intervalMs
    )
}

data class ActiveChargingSummary(
    val chargedPercentage: Int,
    val duration: Long,
    val averagePower: Int?
)

data class BatteryHealthReport(
    var sampleSize: Int = 0,
    var totalChargedPercentage: Int = 0,
    var totalChargedCapacity: Int = 0,
    var estimatingCapacity: Int = 0
)

internal data class IndexedHealthSegment(
    val startSampleId: Long,
    val endSampleId: Long,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val usesUtcTime: Boolean,
    val chargedPercentage: Int,
    val chargedCapacity: Int
)

internal fun healthIntervalDuration(
    currentRecord: BatteryStatsItem,
    nextRecord: BatteryStatsItem
): Long {
    if (nextRecord.captureId != currentRecord.captureId &&
        (nextRecord.elapsedRealtimeMs != null || currentRecord.elapsedRealtimeMs != null)
    ) return 0L
    return nextRecord.secondsSince(currentRecord)
}

internal class StreamingHealthScanner {
    private var startItem: BatteryStatsItem? = null
    private var lastItem: BatteryStatsItem? = null
    private var sampleCount = 0
    private var firstPercentage = 0
    private var maxPercentage = 0
    private var minTimestamp = 0L
    private var maxTimestamp = 0L
    private var chargedCapacitySum = 0.0

    val openRunStartSampleId: Long?
        get() = startItem?.sampleId

    fun accept(record: BatteryStatsItem): IndexedHealthSegment? {
        val power = record.measuredPower?.takeIf { record.isChargingSample() }
        val previous = lastItem
        if (previous == null) {
            if (power != null) startRun(record)
            return null
        }
        val duration = if (power != null) healthIntervalDuration(previous, record) else 0L
        if (power != null && duration in 1L..MAX_RECORD_GAP_SECONDS) {
            sampleCount++
            if (record.batteryPercentage > maxPercentage) {
                maxPercentage = record.batteryPercentage
            }
            minTimestamp = minOf(minTimestamp, record.timestamp)
            maxTimestamp = maxOf(maxTimestamp, record.timestamp)
            val meanPower = (previous.batteryPower.toDouble() + power) / 2.0
            chargedCapacitySum += meanPower * duration / 3600.0
            lastItem = record
            return null
        }
        val emitted = closeRun()
        if (power != null) startRun(record)
        return emitted
    }

    fun finish(): IndexedHealthSegment? = closeRun()

    private fun startRun(record: BatteryStatsItem) {
        startItem = record
        lastItem = record
        sampleCount = 1
        firstPercentage = record.batteryPercentage
        maxPercentage = record.batteryPercentage
        minTimestamp = record.timestamp
        maxTimestamp = record.timestamp
        chargedCapacitySum = 0.0
    }

    private fun closeRun(): IndexedHealthSegment? {
        val start = startItem ?: return null
        val end = lastItem ?: return null
        val chargedPercentage = maxPercentage - firstPercentage
        val result = if (sampleCount > 100 && chargedPercentage > 50) {
            IndexedHealthSegment(
                startSampleId = start.sampleId,
                endSampleId = end.sampleId,
                startTimestamp = minTimestamp,
                endTimestamp = maxTimestamp,
                usesUtcTime = start.elapsedRealtimeMs != null,
                chargedPercentage = chargedPercentage,
                chargedCapacity = chargedCapacitySum.toInt()
            )
        } else {
            null
        }
        startItem = null
        lastItem = null
        sampleCount = 0
        firstPercentage = 0
        maxPercentage = 0
        chargedCapacitySum = 0.0
        return result
    }
}

internal fun aggregateHealthSegments(segments: Iterable<IndexedHealthSegment>): BatteryHealthReport {
    val report = BatteryHealthReport()
    for (segment in segments) {
        report.totalChargedPercentage += segment.chargedPercentage
        report.totalChargedCapacity += segment.chargedCapacity
        report.sampleSize++
    }
    if (report.totalChargedPercentage > 0 && report.totalChargedCapacity > 0) {
        report.estimatingCapacity =
            (report.totalChargedCapacity.toDouble() * 100.0 / report.totalChargedPercentage).toInt()
    }
    return report
}

internal fun BatteryStatsItem.isDischarging(): Boolean =
    batteryPercentage in 0..100 &&
        (batteryStatus == BatteryManager.BATTERY_STATUS_DISCHARGING ||
            batteryStatus == BatteryManager.BATTERY_STATUS_NOT_CHARGING)

private fun BatteryStatsItem.measuredDischargePower(): Int? =
    measuredPower?.takeIf { it <= 0 }?.let { -it }

data class BatteryStatsReport(
    var duration: Long = 0L,
    var percentageDifference: Int? = 0,
    var averagePower: Int? = 0,
    var maxPower: Int? = 0,
    var averageTemperature: Int = 0,
    var maxTemperature: Int = 0,
    var percentageDataPoints: DataPointList = listOf(),
    var powerDataPoints: DataPointList = listOf(),
    var temperatureDataPoints: DataPointList = listOf(),
    var observedEnergy: Double? = null
)

data class BatteryUsageReport(
    val usedPercentage: Int = 0,
    val screenOnDuration: Long = 0L,
    val remainingUsageTime: Long = 0L
)

data class ScreenPowerStats(
    val duration: Long = 0L,
    val usedPercentage: Int = 0,
    val averagePower: Int? = 0,
    val observedEnergy: Double? = null
)

data class PowerConsumptionReport(
    val screenOn: ScreenPowerStats = ScreenPowerStats(),
    val screenOff: ScreenPowerStats = ScreenPowerStats(),
    val appStats: Map<String, BatteryStatsReport> = mapOf()
) {
    internal fun appUsagePercentage(app: BatteryStatsReport): Double? {
        val total = screenOn.observedEnergy?.takeIf { it > 0 } ?: return null
        val appEnergy = app.observedEnergy ?: return null
        return appEnergy / total * screenOn.usedPercentage
    }
}

data class ChargingAnalysisReport(
    val chargingStats: BatteryStatsReport = BatteryStatsReport(),
    val batteryHealth: BatteryHealthReport = BatteryHealthReport()
)

private data class ScreenPowerSummary(
    val screenOn: ScreenPowerStats,
    val screenOff: ScreenPowerStats
)

class BatteryStatsRecordAnalysis private constructor(
    private val records: List<BatteryStatsItem>,
    private val dischargingRecords: List<BatteryStatsItem>,
    private val chargingRecords: List<BatteryStatsItem>,
    private val historical: Boolean,
    private val endpointRecord: BatteryStatsItem? = null,
    private val chargingEndpoint: BatteryStatsItem? = null,
    private val precomputedHealth: BatteryHealthReport? = null
) {
    constructor(
        records: List<BatteryStatsItem>,
        precomputedHealth: BatteryHealthReport? = null
    ) : this(records, emptyList(), emptyList(), false, precomputedHealth = precomputedHealth)

    private val selectedDischargingRecords by lazy {
        if (historical) dischargingRecords else getLastDischargingRecords()
    }
    private val selectedChargingRecords by lazy {
        if (historical) chargingRecords else getLastChargingRecords()
    }

    companion object {
        fun forSession(session: Session, healthRecords: List<BatteryStatsItem>): BatteryStatsRecordAnalysis =
            createForSession(session, healthRecords, null)

        fun forSession(session: Session, healthReport: BatteryHealthReport): BatteryStatsRecordAnalysis =
            createForSession(session, emptyList(), healthReport)

        private fun createForSession(
            session: Session,
            healthRecords: List<BatteryStatsItem>,
            healthReport: BatteryHealthReport?
        ): BatteryStatsRecordAnalysis {
            val last = session.samples.last()
            val endpoint = session.endpoint.copy(
                packageName = last.packageName, status = last.status, power = last.power, temperature = last.temperature
            ).toRecord()
            val samples = session.samples.map(HistorySample::toRecord)
            val charging = session.ref.kind == SessionKind.CHARGING
            return BatteryStatsRecordAnalysis(
                healthRecords,
                if (charging) emptyList() else samples + endpoint,
                if (charging) samples else emptyList(),
                true,
                endpointRecord = endpoint.takeUnless { charging },
                chargingEndpoint = session.endpoint.toRecord().takeIf { charging },
                precomputedHealth = healthReport
            )
        }
    }

    private fun getLastChargingRecords(now: Long = GetTimeStamp()): List<BatteryStatsItem> {
        if (records.isEmpty()) {
            return listOf()
        }
        val activeTail = activeChargingTail(now)
        if (activeTail.size > 10) {
            return activeTail
        }
        var fallbackRecords: List<BatteryStatsItem> = listOf()
        var endPos = records.lastIndex
        while (endPos >= 0) {
            while (endPos >= 0 &&
                !records[endPos].isChargingSample()
            ) {
                endPos--
            }
            if (endPos < 0) {
                break
            }
            var beginPos = endPos
            while (beginPos > 0 &&
                records[beginPos - 1].isChargingSample() &&
                records[beginPos - 1].isInContinuousRunWith(records[beginPos])
            ) {
                beginPos--
            }
            val chargingSession = records.subList(beginPos, endPos + 1)
            if (fallbackRecords.isEmpty()) {
                fallbackRecords = chargingSession
            }
            val chargedPercentage = chargingSession.last().batteryPercentage -
                    chargingSession.first().batteryPercentage
            if (chargedPercentage >= MIN_CHARGING_SESSION_PERCENTAGE) {
                return chargingSession
            }
            endPos = beginPos - 1
        }
        return fallbackRecords
    }

    private fun getLastDischargingRecords(): List<BatteryStatsItem> {
        val end = records.indexOfLast { it.isDischarging() }
        if (end < 0) return emptyList()
        var start = end
        while (start > 0 && records[start - 1].isDischarging()) start--
        return records.subList(start, end + 1)
    }

    fun analyzeUsage(): BatteryUsageReport {
        val screenStats = calculateScreenPowerStats()
        return BatteryUsageReport(
            usedPercentage = screenStats.screenOn.usedPercentage + screenStats.screenOff.usedPercentage,
            screenOnDuration = screenStats.screenOn.duration,
            remainingUsageTime = calculateRemainingUsageTime()
        )
    }

    fun analyzePowerConsumption(designBatteryCapacityMah: Int): PowerConsumptionReport {
        val batteryHealth = calculateBatteryHealth()
        val batteryEnergyCapacityMwh = calculateBatteryEnergyCapacityMwh(
            batteryHealth,
            designBatteryCapacityMah
        )
        val screenStats = calculateScreenPowerStats(batteryEnergyCapacityMwh)
        return PowerConsumptionReport(
            screenOn = screenStats.screenOn,
            screenOff = screenStats.screenOff,
            appStats = calculateAppStats()
        )
    }

    private fun calculateBatteryEnergyCapacityMwh(
        batteryHealth: BatteryHealthReport,
        designBatteryCapacityMah: Int
    ): Double {
        if (batteryHealth.estimatingCapacity > 0) {
            return batteryHealth.estimatingCapacity.toDouble()
        }
        return designBatteryCapacityMah.coerceAtLeast(0) * BATTERY_NOMINAL_VOLTAGE
    }

    fun analyzeCharging(): ChargingAnalysisReport {
        return ChargingAnalysisReport(
            chargingStats = calculateChargingStats(),
            batteryHealth = calculateBatteryHealth()
        )
    }

    private fun activeChargingTail(now: Long): List<BatteryStatsItem> {
        val latest = records.lastOrNull() ?: return emptyList()
        if (!latest.isActiveChargingSample()) {
            return emptyList()
        }
        val clock = if (latest.elapsedRealtimeMs == null) legacyClock(now) else now
        if (clock - latest.timestamp !in 0L..HISTORY_GAP_SECONDS) {
            return emptyList()
        }
        var start = records.lastIndex
        while (start > 0) {
            val prev = records[start - 1]
            if (!prev.isActiveChargingSample() || !prev.isInContinuousRunWith(records[start])) {
                break
            }
            start--
        }
        return records.subList(start, records.size)
    }

    fun analyzeActiveCharging(now: Long = GetTimeStamp()): ActiveChargingSummary? {
        val tail = activeChargingTail(now)
        if (tail.isEmpty()) {
            return null
        }
        val measurements = measureCharging(tail)
        return ActiveChargingSummary(
            chargedPercentage = (tail.last().batteryPercentage - tail.first().batteryPercentage).coerceAtLeast(0),
            duration = measurements.durationMs / 1000,
            averagePower = measurements.averagePower
        )
    }

    fun calculateUsagePercentageDataPoints(): DataPointList {
        val now = GetTimeStamp()
        val cutoff = now - 24L * 3600L
        val legacyOffset = legacyClock(now) - now
        fun BatteryStatsItem.wallTime() = timestamp - if (elapsedRealtimeMs == null) legacyOffset else 0L
        val percentageDataPoints: DataPointMutableList = mutableListOf()
        var previous: BatteryStatsItem? = null
        var positionMs = 0L
        var missingLevel = false
        for (record in records) {
            if (record.wallTime() <= cutoff) continue
            if (record.batteryPercentage !in 0..100) {
                missingLevel = true
                continue
            }
            val last = previous
            positionMs += when {
                last == null -> (record.wallTime() - cutoff) * 1000
                record.sameMonotonicClock(last) -> record.millisSince(last).coerceAtLeast(0)
                else -> ((record.wallTime() - last.wallTime()) * 1000).coerceAtLeast(0)
            }
            previous = record
            val x = positionMs / 1000f
            val y = record.batteryPercentage.toFloat()
            if (last != null && (missingLevel || !last.isInDischargePlotOrStandbyRunWith(record))) {
                val lastX = percentageDataPoints.last().first
                percentageDataPoints.markGap((lastX + x) / 2)
            }
            missingLevel = false
            val point = percentageDataPoints.lastOrNull()
            val extendsPlateau = point?.second == y &&
                percentageDataPoints.getOrNull(percentageDataPoints.lastIndex - 1)?.second == y
            if (point?.second != null && (point.first == x || extendsPlateau)) {
                percentageDataPoints[percentageDataPoints.lastIndex] = x to y
            } else {
                percentageDataPoints.add(x to y)
            }
        }
        return percentageDataPoints
    }

    private fun estimateScreenOffDuration(
        currentRecord: BatteryStatsItem,
        nextRecord: BatteryStatsItem
    ): Long {
        val intervalDuration = getIntervalDuration(currentRecord, nextRecord)
        if (intervalDuration <= 0L) {
            return 0L
        }

        val currentScreenOff = currentRecord.packageName == "standby"
        val nextScreenOff = nextRecord.packageName == "standby"
        val estimatedDuration = when {
            intervalDuration > HISTORY_GAP_SECONDS -> intervalDuration
            currentScreenOff || nextScreenOff -> intervalDuration
            intervalDuration >= MAX_CONTINUOUS_SCREEN_ON_GAP_SECONDS ->
                intervalDuration - EXPECTED_SCREEN_ON_RECORD_INTERVAL_SECONDS
            else -> 0L
        }
        return estimatedDuration.coerceIn(0L, intervalDuration)
    }

    private fun getIntervalDuration(
        currentRecord: BatteryStatsItem,
        nextRecord: BatteryStatsItem
    ): Long = if (currentRecord.batteryPercentage in 0..100 && nextRecord.batteryPercentage in 0..100 &&
        currentRecord.isInDischargePlotOrStandbyRunWith(nextRecord)
    ) {
        nextRecord.secondsSince(currentRecord)
    } else 0L

    private fun calculateScreenPowerStats(
        batteryEnergyCapacityMwh: Double = 0.0
    ): ScreenPowerSummary {
        var screenOnDuration = 0L
        var screenOffDuration = 0L
        var measuredScreenOnDuration = 0L
        var screenOnEnergy = 0.0
        var totalUsedPercentage = 0
        var screenOffUsedPercentage = 0.0
        for (i in 0 until selectedDischargingRecords.lastIndex) {
            val currentRecord = selectedDischargingRecords[i]
            val nextRecord = selectedDischargingRecords[i + 1]
            val intervalDuration = getIntervalDuration(currentRecord, nextRecord)
            if (intervalDuration <= 0L) {
                continue
            }

            val intervalScreenOffDuration = estimateScreenOffDuration(currentRecord, nextRecord)
            val intervalScreenOnDuration = intervalDuration - intervalScreenOffDuration
            screenOffDuration += intervalScreenOffDuration
            screenOnDuration += intervalScreenOnDuration
            currentRecord.measuredDischargePower()?.let { power ->
                screenOnEnergy += power.toDouble() * intervalScreenOnDuration
                measuredScreenOnDuration += intervalScreenOnDuration
            }

            val intervalUsedPercentage =
                (currentRecord.batteryPercentage - nextRecord.batteryPercentage).coerceAtLeast(0)
            totalUsedPercentage += intervalUsedPercentage
            screenOffUsedPercentage += intervalUsedPercentage.toDouble() *
                    intervalScreenOffDuration.toDouble() / intervalDuration.toDouble()
        }

        val roundedScreenOffUsedPercentage =
            screenOffUsedPercentage.roundToInt().coerceIn(0, totalUsedPercentage)
        val screenOnAvgPower = when {
            screenOnDuration == 0L -> 0.0
            measuredScreenOnDuration > 0L -> screenOnEnergy / measuredScreenOnDuration
            else -> null
        }
        val screenOnAveragePower = screenOnAvgPower?.toInt()
        val estimatedScreenOnEnergy = (screenOnAvgPower ?: 0.0) * screenOnDuration
        val totalEnergy = batteryEnergyCapacityMwh.coerceAtLeast(0.0) *
                totalUsedPercentage / 100.0 * SECONDS_PER_HOUR
        val screenOffAveragePower = if (screenOffDuration == 0L) {
            0
        } else if (batteryEnergyCapacityMwh > 0.0 && (screenOnDuration == 0L || screenOnAvgPower != null)) {
            ((totalEnergy - estimatedScreenOnEnergy) / screenOffDuration)
                .coerceAtLeast(0.0)
                .toInt()
        } else {
            null
        }

        return ScreenPowerSummary(
            screenOn = ScreenPowerStats(
                duration = screenOnDuration,
                usedPercentage = totalUsedPercentage - roundedScreenOffUsedPercentage,
                averagePower = screenOnAveragePower,
                observedEnergy = screenOnEnergy.takeIf { measuredScreenOnDuration > 0 }
            ),
            screenOff = ScreenPowerStats(
                duration = screenOffDuration,
                usedPercentage = roundedScreenOffUsedPercentage,
                averagePower = screenOffAveragePower
            )
        )
    }

    private fun calculateRemainingUsageTime(): Long {
        val latestRecord = records.lastOrNull() ?: return 0L
        if (!latestRecord.isDischarging() || latestRecord.batteryPercentage <= 0) {
            return 0L
        }

        var nextRecord = latestRecord
        var screenOnDuration = 0L
        var screenOnUsedPercentage = 0.0
        for (i in records.lastIndex - 1 downTo 0) {
            val candidate = records[i]
            val intervalDuration = getIntervalDuration(candidate, nextRecord)
            if (!candidate.isDischarging() || intervalDuration <= 0) {
                break
            }

            val intervalUsedPercentage = candidate.batteryPercentage - nextRecord.batteryPercentage
            if (intervalUsedPercentage < 0) {
                break
            }

            val sampleDuration = latestRecord.secondsSince(candidate)
            val usedPercentage = candidate.batteryPercentage - latestRecord.batteryPercentage
            if (sampleDuration > REMAINING_TIME_LOOKBACK_SECONDS ||
                usedPercentage > MAX_REMAINING_TIME_SAMPLE_DROP_PERCENTAGE
            ) {
                break
            }

            val screenOffDuration = estimateScreenOffDuration(candidate, nextRecord)
            val intervalScreenOnDuration = intervalDuration - screenOffDuration
            if (intervalScreenOnDuration > 0L) {
                screenOnDuration += intervalScreenOnDuration
                screenOnUsedPercentage += intervalUsedPercentage.toDouble() *
                        intervalScreenOnDuration.toDouble() / intervalDuration.toDouble()
            }
            nextRecord = candidate
        }

        if (screenOnDuration < MIN_REMAINING_TIME_SCREEN_ON_DURATION_SECONDS ||
            screenOnUsedPercentage <= 0.0
        ) {
            return 0L
        }

        return (screenOnDuration.toDouble() * latestRecord.batteryPercentage /
                screenOnUsedPercentage)
            .roundToLong()
    }

    private class AppUsageSamples {
        private var count = 0
        private var seconds = 0L
        private var usedPercentage = 0.0
        private var powerSeconds = 0.0
        private var measuredPowerDuration = 0L
        private var temperatureSeconds = 0.0
        private var maxPower: Int? = null
        private var maxTemperature = Int.MIN_VALUE
        private val levels: DataPointMutableList = mutableListOf()
        private val powers: DataPointMutableList = mutableListOf()
        private val temperatures: DataPointMutableList = mutableListOf()

        fun add(sample: BatteryStatsItem, screenOnSeconds: Long, used: Double) {
            count++
            val power = sample.measuredDischargePower()
            if (power != null) maxPower = maxOf(maxPower ?: power, power)
            maxTemperature = maxOf(maxTemperature, sample.batteryTemperature)
            if (screenOnSeconds == 0L) return
            val chartTime = seconds.toFloat()
            levels.add(chartTime to sample.batteryPercentage.toFloat())
            if (power != null) {
                powers.add(chartTime to power / 1000f)
                powerSeconds += power.toDouble() * screenOnSeconds
                measuredPowerDuration += screenOnSeconds
            } else {
                powers.markGap(chartTime)
            }
            temperatures.add(chartTime to sample.batteryTemperature.toFloat())
            seconds += screenOnSeconds
            usedPercentage += used
            temperatureSeconds += sample.batteryTemperature.toDouble() * screenOnSeconds
        }

        fun report(): BatteryStatsReport? {
            if (count <= 10 || seconds == 0L) return null
            return BatteryStatsReport(
                duration = seconds,
                percentageDifference = usedPercentage.roundToInt(),
                averagePower = if (measuredPowerDuration > 0) (powerSeconds / measuredPowerDuration).toInt() else null,
                maxPower = maxPower,
                averageTemperature = (temperatureSeconds / seconds).toInt(),
                maxTemperature = maxTemperature,
                percentageDataPoints = levels,
                powerDataPoints = powers,
                temperatureDataPoints = temperatures,
                observedEnergy = powerSeconds.takeIf { measuredPowerDuration > 0 }
            )
        }
    }

    private fun calculateAppStats(): Map<String, BatteryStatsReport> {
        val samplesByApp = mutableMapOf<String, AppUsageSamples>()
        val rows = selectedDischargingRecords
        for ((index, current) in rows.withIndex()) {
            if (current === endpointRecord || current.packageName == "standby") continue
            val next = rows.getOrNull(index + 1)
            val interval = if (next != null) getIntervalDuration(current, next) else 0L
            val screenOn = if (next != null && interval > 0) {
                interval - estimateScreenOffDuration(current, next)
            } else 0L
            val used = if (next != null && screenOn > 0) {
                (current.batteryPercentage - next.batteryPercentage).coerceAtLeast(0).toDouble() *
                    screenOn / interval
            } else 0.0
            samplesByApp.getOrPut(current.packageName, ::AppUsageSamples).add(current, screenOn, used)
        }
        return buildMap {
            for ((name, samples) in samplesByApp) {
                samples.report()?.let { put(name, it) }
            }
        }
    }

    private data class ChargingMeasurements(val durationMs: Long, val averagePower: Int?)

    private fun measureCharging(
        samples: List<BatteryStatsItem>,
        endpoint: BatteryStatsItem? = null,
        onSample: ((BatteryStatsItem, Long) -> Unit)? = null
    ): ChargingMeasurements {
        var observedDuration = 0L
        var observedPowerDuration = 0L
        var weightedPower = 0.0
        var hasChargingSample = false
        for ((index, sample) in samples.withIndex()) {
            onSample?.invoke(sample, observedDuration)
            val charging = sample.isChargingSample()
            hasChargingSample = hasChargingSample || charging
            val next = samples.getOrNull(index + 1) ?: endpoint ?: continue
            if (sample.batteryPercentage !in 0..100 || next.batteryPercentage !in 0..100 ||
                !sample.isInContinuousRunWith(next)
            ) continue
            val interval = next.millisSince(sample)
            observedDuration += interval
            val power = sample.measuredPower
            val nextPower = next.measuredPower
            if (next !== endpoint && power != null && nextPower != null && (charging || next.isChargingSample())) {
                weightedPower += (power.coerceAtLeast(0).toDouble() + nextPower.coerceAtLeast(0)) / 2 * interval
                observedPowerDuration += interval
            }
        }
        val averagePower = if (observedPowerDuration > 0) {
            (weightedPower / observedPowerDuration).toInt()
        } else if (hasChargingSample) {
            samples.singleOrNull()?.measuredPower?.coerceAtLeast(0)
        } else 0
        return ChargingMeasurements(observedDuration, averagePower)
    }

    private fun calculateChargingStats(): BatteryStatsReport {
        val samples = selectedChargingRecords
        if (samples.isEmpty() || !historical && samples.size <= 10) return BatteryStatsReport()
        val measuredSamples = samples.filter { it.batteryPercentage in 0..100 }
        if (measuredSamples.isEmpty()) return BatteryStatsReport()

        val first = samples.first()
        val last = chargingEndpoint ?: samples.last()
        val levels: DataPointMutableList = mutableListOf()
        val powers: DataPointMutableList = mutableListOf()
        val temperatures: DataPointMutableList = mutableListOf()
        var maxPower: Int? = null
        var previous: BatteryStatsItem? = null
        val measurements = measureCharging(samples, chargingEndpoint) { sample, observedDuration ->
            val plottedTime = if (historical) observedDuration else sample.millisSince(first)
            val chartTime = plottedTime / 1000f
            val knownLevel = sample.batteryPercentage in 0..100
            if (!knownLevel || previous?.isInContinuousRunWith(sample) == false) {
                levels.markGap(chartTime)
                powers.markGap(chartTime)
                temperatures.markGap(chartTime)
            }
            previous = sample
            if (!knownLevel) return@measureCharging
            levels.add(chartTime to sample.batteryPercentage.toFloat())
            val power = sample.measuredPower?.coerceAtLeast(0)
            if (power != null) {
                maxPower = maxOf(maxPower ?: power, power)
                powers.add(chartTime to power / 1000f)
            } else {
                powers.markGap(chartTime)
            }
            temperatures.add(chartTime to sample.batteryTemperature.toFloat())

        }
        if (chargingEndpoint != null && last.batteryPercentage in 0..100) {
            val chartTime = measurements.durationMs / 1000f
            if (!samples.last().isInContinuousRunWith(last)) levels.markGap(chartTime)
            levels.add(chartTime to last.batteryPercentage.toFloat())
        }
        return BatteryStatsReport(
            duration = measurements.durationMs / 1000,
            percentageDifference = if (first.batteryPercentage in 0..100 && last.batteryPercentage in 0..100) {
                last.batteryPercentage - first.batteryPercentage
            } else null,
            averagePower = measurements.averagePower,
            maxPower = maxPower,
            averageTemperature = measuredSamples.map { it.batteryTemperature }.average().toInt(),
            maxTemperature = measuredSamples.maxOf { it.batteryTemperature },
            percentageDataPoints = levels,
            powerDataPoints = powers,
            temperatureDataPoints = temperatures
        )
    }

    private fun calculateBatteryHealth(): BatteryHealthReport {
        precomputedHealth?.let { return it }
        if (records.isEmpty()) return BatteryHealthReport()
        val scanner = StreamingHealthScanner()
        val segments = mutableListOf<IndexedHealthSegment>()
        for (record in records) {
            scanner.accept(record)?.let(segments::add)
        }
        scanner.finish()?.let(segments::add)
        return aggregateHealthSegments(segments)
    }
}
