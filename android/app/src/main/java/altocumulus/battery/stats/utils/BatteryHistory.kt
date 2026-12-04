package altocumulus.battery.stats.utils

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.io.Serializable
import java.security.MessageDigest
import java.security.DigestOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val HISTORY_WINDOW_SECONDS = 30L * 24 * 3600
internal const val HISTORY_CHART_MAX_PADDING = 3600L
// 12 missed screen-off samples (10s), or 60 screen-on samples (2s).
const val HISTORY_GAP_SECONDS = 120L
// Up to 60 min Android Doze standby intervals remain continuous when standby state is observed.
const val STANDBY_GAP_SECONDS = 3600L
const val BATTERY_PLUGGED_WIRELESS_MASK = 4
private const val EXTENDED_MIN_DELTA_PERCENT = 5
private const val EXTENDED_MIN_DISCHARGE_SECONDS = 2 * 3600L
private const val POWER_BROADCAST_SETTLE_MS = 5000L

enum class ChargeSource { UNKNOWN, WIRED, WIRELESS }

enum class HistoryFilterTier(val storageValue: String, val label: String) {
    OFF("off", "关闭"),
    STANDARD("standard", "标准"),
    EXTENDED("extended", "扩展");

    companion object {
        fun fromStorage(raw: String?, legacyEnabled: Boolean): HistoryFilterTier =
            entries.firstOrNull { it.storageValue == raw }
                ?: if (legacyEnabled) STANDARD else OFF
    }
}

data class HistoryFilterSpec(
    val tier: HistoryFilterTier = HistoryFilterTier.STANDARD,
    val hideWirelessCharging: Boolean = false
) {
    val isFilteringActive: Boolean
        get() = tier != HistoryFilterTier.OFF || hideWirelessCharging

    internal fun matches(session: HistorySessionSummary): Boolean {
        if (hideWirelessCharging &&
            session.ref.kind == SessionKind.CHARGING &&
            session.chargeSource == ChargeSource.WIRELESS
        ) {
            return false
        }
        if (!session.hasBoundaryLevels) return true
        return when (tier) {
            HistoryFilterTier.OFF -> true
            HistoryFilterTier.STANDARD -> !session.isShortZeroChange
            HistoryFilterTier.EXTENDED -> {
                val absDelta = kotlin.math.abs(session.lastPercentage - session.firstPercentage)
                when {
                    absDelta == 0 -> false
                    session.ref.kind == SessionKind.CHARGING -> absDelta >= EXTENDED_MIN_DELTA_PERCENT
                    else -> absDelta >= EXTENDED_MIN_DELTA_PERCENT || session.duration >= EXTENDED_MIN_DISCHARGE_SECONDS
                }
            }
        }
    }
}

enum class HistoryNetwork(val code: Int) {
    WLAN(1), CELLULAR(2), OFFLINE(0);

    companion object {
        fun fromCode(code: Int): HistoryNetwork = when (code) {
            WLAN.code -> WLAN
            CELLULAR.code -> CELLULAR
            else -> OFFLINE
        }

        fun classify(
            hasInternet: Boolean,
            wifi: Boolean,
            cellular: Boolean,
            other: Boolean,
            previousOnline: HistoryNetwork? = null
        ): HistoryNetwork = when {
            !hasInternet || !(wifi || cellular || other) -> OFFLINE
            wifi -> WLAN
            cellular -> CELLULAR
            else -> previousOnline?.takeIf { it != OFFLINE } ?: WLAN
        }
    }
}

enum class SessionKind { CHARGING, DISCHARGING }
enum class SessionBoundary { STATE_CHANGE, GAP, UNKNOWN, RETENTION, LATEST }

data class HistorySample(
    val timestamp: Long,
    val packageName: String,
    val status: Int,
    val percentage: Int,
    val power: Int,
    val temperature: Int,
    val networkType: Int = 0,
    val powerConnected: Int = -1,
    val powerEvent: Int = 0,
    val captureId: Long = 0,
    val pluggedType: Int = 0,
    val sampleId: Long = 0,
    val elapsedRealtimeMs: Long? = null,
    val bootCount: Int? = null
) {
    internal val chartTime: Long get() = elapsedRealtimeMs ?: timestamp

    internal fun sameMonotonicClock(other: HistorySample): Boolean =
        altocumulus.battery.stats.utils.sameMonotonicClock(captureId, bootCount, other.captureId, other.bootCount)

    internal fun isInContinuousChartRunWith(next: HistorySample): Boolean {
        val intervalMs = next.millisSince(this)
        if (captureId == next.captureId && intervalMs in 0L..(HISTORY_GAP_SECONDS * 1000)) return true
        if (sameMonotonicClock(next) && intervalMs in 0L..(HISTORY_GAP_SECONDS * 1000) &&
            !isActiveChargingValues(powerConnected, status, powerEvent) &&
            !isActiveChargingValues(next.powerConnected, next.status, next.powerEvent) &&
            percentage in 0..100 && next.percentage in 0..100
        ) {
            return true
        }
        return isDischargeStandbyRunPair(
            prevPkg = packageName,
            prevConnected = powerConnected,
            prevStatus = status,
            prevPowerEvent = powerEvent,
            prevPercentage = percentage,
            prevCapture = captureId,
            prevBoot = bootCount,
            nextPkg = next.packageName,
            nextConnected = next.powerConnected,
            nextStatus = next.status,
            nextPowerEvent = next.powerEvent,
            nextPercentage = next.percentage,
            nextCapture = next.captureId,
            nextBoot = next.bootCount,
            intervalMs = intervalMs
        )
    }

    internal fun millisSince(previous: HistorySample): Long =
        sampleIntervalMs(previous.timestamp, previous.captureId, previous.elapsedRealtimeMs,
            timestamp, captureId, elapsedRealtimeMs, previous.bootCount, bootCount)

    fun toRecord() = BatteryStatsItem(timestamp, packageName, status, percentage, power, temperature,
        networkType, powerConnected, powerEvent, captureId, pluggedType, sampleId, elapsedRealtimeMs, bootCount)
    companion object {
        fun from(row: BatteryStatsItem) = HistorySample(row.timestamp, row.packageName,
            row.batteryStatus, row.batteryPercentage, row.batteryPower, row.batteryTemperature,
            row.networkType, row.powerConnected, row.powerEvent, row.captureId, row.pluggedType,
            row.sampleId, row.elapsedRealtimeMs, row.bootCount)
    }
}

/** Persisted identity of a hidden session. Matching against this key leaves the recorded samples intact. */
data class DeletedSessionKey(
    val kind: SessionKind,
    val firstTimestamp: Long,
    val lastTimestamp: Long,
    val digest: String
)

/** Identifies a session across screens. A fresh snapshot must still resolve it before showing details. */
data class SessionRef(
    val kind: SessionKind,
    val firstTimestamp: Long,
    val lastTimestamp: Long,
    val sampleCount: Int,
    val digest: String,
    val previousDigest: String?,
    val followingDigest: String?,
    val start: SessionBoundary,
    val end: SessionBoundary
) : Serializable

internal fun SessionRef.toDeletedKey(): DeletedSessionKey =
    DeletedSessionKey(kind, firstTimestamp, lastTimestamp, digest)

internal const val BOUNDARY_DELETION_PREFIX = "boundary:"

internal fun SessionRef.toBoundaryDeletionKey(firstSampleId: Long, endpointSampleId: Long): DeletedSessionKey =
    if (firstSampleId > 0 && endpointSampleId > 0) {
        DeletedSessionKey(kind, firstTimestamp, lastTimestamp, "$BOUNDARY_DELETION_PREFIX$firstSampleId:$endpointSampleId")
    } else toDeletedKey()

internal fun chargeSourceFromSamples(kind: SessionKind, samples: List<HistorySample>): ChargeSource {
    if (kind != SessionKind.CHARGING) return ChargeSource.UNKNOWN
    var wireless = 0
    var wired = 0
    for (sample in samples) {
        val plugged = sample.pluggedType
        if (plugged <= 0) continue
        if ((plugged and BATTERY_PLUGGED_WIRELESS_MASK) != 0) wireless++ else wired++
    }
    if (wireless == 0 && wired == 0) return ChargeSource.UNKNOWN
    return if (wireless >= wired) ChargeSource.WIRELESS else ChargeSource.WIRED
}

data class Session(val ref: SessionRef, val samples: List<HistorySample>, val endpoint: HistorySample) {
    val duration: Long get() = endpoint.millisSince(samples.first()) / 1000
    val usesUtcTime: Boolean get() = endpoint.elapsedRealtimeMs != null
    internal val chartPadding: Long get() = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)
    internal val summary by lazy {
        HistorySessionSummary(ref, samples.first().percentage, endpoint.percentage,
            chargeSourceFromSamples(ref.kind, samples), duration, usesUtcTime,
            ref.toBoundaryDeletionKey(samples.first().sampleId, endpoint.sampleId))
    }
}

internal data class HistorySessionSummary(
    val ref: SessionRef,
    val firstPercentage: Int,
    val lastPercentage: Int,
    val chargeSource: ChargeSource = ChargeSource.UNKNOWN,
    val duration: Long = ref.lastTimestamp - ref.firstTimestamp,
    val usesUtcTime: Boolean = false,
    val deletionKey: DeletedSessionKey = ref.toDeletedKey()
) {
    val hasBoundaryLevels: Boolean get() = firstPercentage in 0..100 && lastPercentage in 0..100

    fun isDeleted(keys: Set<DeletedSessionKey>): Boolean =
        keys.isNotEmpty() && (deletionKey in keys || ref.toDeletedKey() in keys)
}

internal val HistorySessionSummary.chartPadding: Long
    get() = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)

internal val HistorySessionSummary.isShortZeroChange: Boolean
    get() = hasBoundaryLevels && firstPercentage == lastPercentage && duration < 10 * 60L

internal data class IndexedHistorySession(
    val summary: HistorySessionSummary,
    val minTimestamp: Long,
    val captureId: Long,
    val firstSampleId: Long,
    val endpointSampleId: Long,
    val firstChartTime: Long,
    val endpointChartTime: Long,
    val chartPadding: Long
)

internal class StreamingSessionScanner(
    private val collectSamples: Boolean = false,
    private var initialOpenBoundary: SessionBoundary? = null
) {
    data class EmittedSession(
        val indexed: IndexedHistorySession,
        val session: Session?
    )

    private var candidate = mutableListOf<HistorySample>()
    private var startBoundary = SessionBoundary.STATE_CHANGE
    private val pendingOpposite = mutableListOf<HistorySample>()

    val openSessionStartSampleId: Long?
        get() = candidate.firstOrNull()?.sampleId

    val openSessionStartBoundary: SessionBoundary?
        get() = if (candidate.isNotEmpty()) startBoundary else null

    fun accept(row: HistorySample): EmittedSession? {
        val first = candidate.firstOrNull()
        if (first != null && (first.elapsedRealtimeMs == null) != (row.elapsedRealtimeMs == null)) {
            reset()
        }
        val opening = candidate.firstOrNull()
        val connected = opening?.powerConnected
        val eventState = when (row.powerEvent) { 1 -> 1; 2 -> 0; else -> null }
        val usableLevel = row.elapsedRealtimeMs == null || row.percentage in 0..100
        var emitted: EmittedSession? = null

        if (eventState != null && row.powerConnected == eventState) {
            initialOpenBoundary = null
            if (opening != null && connected != eventState) {
                val previous = candidate.last()
                val captureChanged = previous.captureId != row.captureId ||
                    (previous.bootCount != null && row.bootCount != null && previous.bootCount != row.bootCount)
                emitted = if (captureChanged) {
                    emitCandidateWithGapEnd()
                } else {
                    emitCandidateWithEndpoint(row, SessionBoundary.STATE_CHANGE)
                }
            }
            if (opening == null || connected != eventState ||
                (startBoundary == SessionBoundary.GAP && candidate.size == 1 && candidate.first().powerEvent == 0)
            ) {
                candidate = mutableListOf(row)
                startBoundary = SessionBoundary.STATE_CHANGE
            } else {
                candidate.add(row)
            }
            pendingOpposite.clear()
            return emitted
        }

        if (opening == null) {
            val openBoundary = initialOpenBoundary
            initialOpenBoundary = null
            if (openBoundary != null && eventState == null && usableLevel && row.powerConnected in 0..1) {
                candidate = mutableListOf(row)
                startBoundary = openBoundary
            } else {
                reset()
            }
            return null
        }
        initialOpenBoundary = null

        if (eventState != null) {
            reset()
            return null
        }

        if (row.powerConnected !in 0..1) {
            if (row.powerConnected == -1) {
                reset()
            }
            return null
        }

        if (!usableLevel) {
            return null
        }

        val previous = candidate.last()
        val captureChanged = previous.captureId != row.captureId ||
            (previous.bootCount != null && row.bootCount != null && previous.bootCount != row.bootCount)

        if (row.powerConnected == connected) {
            if (captureChanged) {
                pendingOpposite.clear()
                if (isUnobservedCycleSplit(previous, row, connected)) {
                    emitted = emitCandidateWithGapEnd()
                    candidate = mutableListOf(row)
                    startBoundary = SessionBoundary.GAP
                } else {
                    candidate.add(row)
                }
            } else {
                val settleStart = pendingOpposite.firstOrNull()
                if (settleStart != null && row.millisSince(settleStart) !in 0L..POWER_BROADCAST_SETTLE_MS) {
                    emitted = emitCandidateWithEndpoint(settleStart, SessionBoundary.STATE_CHANGE)
                    candidate = (pendingOpposite + row).toMutableList()
                    startBoundary = SessionBoundary.STATE_CHANGE
                } else {
                    candidate.add(row)
                }
                pendingOpposite.clear()
            }
            return emitted
        }

        if (row.elapsedRealtimeMs == null) {
            reset()
            return null
        }

        if (captureChanged) {
            pendingOpposite.clear()
            emitted = emitCandidateWithGapEnd()
            candidate = mutableListOf(row)
            startBoundary = SessionBoundary.GAP
            return emitted
        }

        val settleStart = pendingOpposite.firstOrNull()
        if (settleStart == null) {
            pendingOpposite.add(row)
        } else if (row.millisSince(settleStart) > POWER_BROADCAST_SETTLE_MS) {
            emitted = emitCandidateWithEndpoint(settleStart, SessionBoundary.STATE_CHANGE)
            candidate = (pendingOpposite + row).toMutableList()
            startBoundary = SessionBoundary.STATE_CHANGE
            pendingOpposite.clear()
        } else {
            pendingOpposite.add(row)
        }
        return emitted
    }

    fun finishBoundary(endBoundary: SessionBoundary): EmittedSession? {
        val emitted = when (endBoundary) {
            SessionBoundary.GAP -> emitCandidateWithGapEnd()
            SessionBoundary.STATE_CHANGE -> pendingOpposite.firstOrNull()?.let {
                emitCandidateWithEndpoint(it, SessionBoundary.STATE_CHANGE)
            }
            else -> null
        }
        reset()
        return emitted
    }

    private fun reset() {
        candidate.clear()
        startBoundary = SessionBoundary.STATE_CHANGE
        pendingOpposite.clear()
    }

    private fun isUnobservedCycleSplit(prev: HistorySample, next: HistorySample, connected: Int?): Boolean {
        if (prev.percentage !in 0..100 || next.percentage !in 0..100) return false
        return when (connected) {
            0 -> next.percentage >= prev.percentage + 3
            1 -> next.percentage <= prev.percentage - 5 && next.millisSince(prev) > HISTORY_GAP_SECONDS * 1000
            else -> false
        }
    }

    private fun emitCandidateWithGapEnd(): EmittedSession? {
        if (candidate.size < 2) return null
        val samples = candidate.dropLast(1)
        val endpoint = candidate.last()
        return buildEmittedSession(samples, endpoint, SessionBoundary.GAP)
    }

    private fun emitCandidateWithEndpoint(endpoint: HistorySample, endBoundary: SessionBoundary): EmittedSession? {
        if (candidate.isEmpty()) return null
        return buildEmittedSession(candidate.toList(), endpoint, endBoundary)
    }

    private fun buildEmittedSession(
        samples: List<HistorySample>,
        endpoint: HistorySample,
        endBoundary: SessionBoundary
    ): EmittedSession {
        val opening = samples.first()
        val sessionKind = if (opening.powerConnected == 1) SessionKind.CHARGING else SessionKind.DISCHARGING
        val ref = SessionRef(
            sessionKind,
            opening.timestamp,
            endpoint.timestamp,
            samples.size,
            digest(samples),
            digest(listOf(opening)),
            digest(listOf(endpoint)),
            startBoundary,
            endBoundary
        )
        val duration = endpoint.millisSince(opening) / 1000
        val usesUtcTime = endpoint.elapsedRealtimeMs != null
        val chartPadding = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)
        val summary = HistorySessionSummary(
            ref = ref,
            firstPercentage = opening.percentage,
            lastPercentage = endpoint.percentage,
            chargeSource = chargeSourceFromSamples(sessionKind, samples),
            duration = duration,
            usesUtcTime = usesUtcTime,
            deletionKey = ref.toBoundaryDeletionKey(opening.sampleId, endpoint.sampleId)
        )
        val indexed = IndexedHistorySession(
            summary = summary,
            minTimestamp = minOf(endpoint.timestamp, samples.minOf { it.timestamp }),
            captureId = endpoint.captureId,
            firstSampleId = opening.sampleId,
            endpointSampleId = endpoint.sampleId,
            firstChartTime = opening.chartTime,
            endpointChartTime = endpoint.chartTime,
            chartPadding = chartPadding
        )
        val session = if (collectSamples) Session(ref, samples, endpoint) else null
        return EmittedSession(indexed, session)
    }
}

internal class HistoryData(val snapshot: HistorySnapshot) {
    val sessions: List<HistorySessionSummary> = snapshot.summaries.asReversed()
}

internal fun visibleHistorySessions(
    sessions: List<HistorySessionSummary>,
    filter: HistoryFilterSpec
): List<HistorySessionSummary> = sessions.filter { filter.matches(it) }

internal data class HistoryListPresentation(
    val groups: Map<String, List<HistorySessionSummary>>,
    val hiddenCount: Int
)

internal fun historySessionGroups(
    sessions: List<HistorySessionSummary>,
    filter: HistoryFilterSpec,
    utcDayLabel: ((Long) -> String)? = null,
    dayLabel: (Long) -> String
): HistoryListPresentation {
    val visible = visibleHistorySessions(sessions, filter)
    return HistoryListPresentation(
        groups = visible.groupBy {
            val label = if (it.usesUtcTime) utcDayLabel ?: dayLabel else dayLabel
            label(it.ref.firstTimestamp)
        },
        hiddenCount = sessions.size - visible.size
    )
}

internal sealed interface HistorySelectionMode {
    data object Idle : HistorySelectionMode

    sealed interface Active : HistorySelectionMode {
        val selectedKeys: Set<DeletedSessionKey>
    }

    data class Editing(override val selectedKeys: Set<DeletedSessionKey>) : Active
    data class Confirming(override val selectedKeys: Set<DeletedSessionKey>) : Active {
        init { require(selectedKeys.isNotEmpty()) }
    }
    data class Deleting(override val selectedKeys: Set<DeletedSessionKey>) : Active {
        init { require(selectedKeys.isNotEmpty()) }
    }

    val isActive: Boolean get() = this is Active

    fun enter(key: DeletedSessionKey): HistorySelectionMode =
        if (this is Idle) Editing(setOf(key)) else this

    fun exit(): HistorySelectionMode = when (this) {
        is Confirming -> dismissDelete()
        is Deleting -> this
        else -> Idle
    }

    fun toggle(key: DeletedSessionKey): HistorySelectionMode {
        if (this !is Editing) return this
        val next = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
        return copy(selectedKeys = next)
    }

    fun toggleBatch(keys: Collection<DeletedSessionKey>): HistorySelectionMode {
        if (this !is Editing || keys.isEmpty()) return this
        val keySet = if (keys is Set<DeletedSessionKey>) keys else keys.toSet()
        val next = if (keySet.all { it in selectedKeys }) {
            selectedKeys - keySet
        } else {
            selectedKeys + keySet
        }
        return copy(selectedKeys = next)
    }

    fun requestDelete(): HistorySelectionMode =
        if (this is Editing && selectedKeys.isNotEmpty()) Confirming(selectedKeys) else this

    fun dismissDelete(): HistorySelectionMode =
        if (this is Confirming) Editing(selectedKeys) else this

    fun beginDelete(): Deleting? =
        if (this is Confirming) Deleting(selectedKeys) else null

    fun failDelete(): HistorySelectionMode =
        if (this is Deleting) Editing(selectedKeys) else this

    fun pruneToVisible(visibleKeys: Set<DeletedSessionKey>): HistorySelectionMode {
        if (this !is Active || this is Deleting) return this
        val pruned = selectedKeys.intersect(visibleKeys)
        if (pruned.size == selectedKeys.size) return this
        return if (this is Confirming && pruned.isNotEmpty()) Confirming(pruned) else Editing(pruned)
    }
}

class HistorySnapshot private constructor(
    val sessions: List<Session>,
    internal val indexedSessions: List<IndexedHistorySession>,
    private val rows: List<HistorySample>,
    private val builtAt: Long,
    legacyNow: Long,
    internal val lastSampleId: Long,
    internal val lastCaptureId: Long? = null,
    internal val lastPowerConnected: Int? = null,
    internal val isIndexed: Boolean,
    private val sessionLoader: ((IndexedHistorySession) -> Session?)? = null,
    private val sliceLoader: ((IndexedHistorySession, Long, Long) -> List<HistorySample>)? = null,
    private val healthLoader: ((IndexedHistorySession, Long) -> BatteryHealthReport)? = null
) {
    internal val summaries: List<HistorySessionSummary> = indexedSessions.map { it.summary }
    private val indexedByRef = indexedSessions.associateBy { it.summary.ref }
    internal val legacyClockOffset = legacyNow - builtAt

    internal val expiresAt = indexedSessions.minOfOrNull {
        it.minTimestamp + HISTORY_WINDOW_SECONDS + 1 +
            if (it.summary.usesUtcTime) 0L else -legacyClockOffset
    } ?: Long.MAX_VALUE
    internal val chartTailEnd = indexedSessions.filterNot { it.summary.usesUtcTime }
        .maxOfOrNull { it.summary.ref.lastTimestamp + it.chartPadding } ?: Long.MIN_VALUE
    private val legacyEnd = rows.indexOfFirst { it.elapsedRealtimeMs != null }.let {
        if (it == -1) rows.size else it
    }
    private val captureRanges = buildMap {
        var start = legacyEnd
        while (start < rows.size) {
            val capture = rows[start].captureId
            var end = start + 1
            while (end < rows.size && rows[end].captureId == capture) end++
            put(capture, start until end)
            start = end
        }
    }
    private val chartBoundsByCapture = indexedSessions.filter { it.summary.usesUtcTime }.groupBy { it.captureId }
        .mapValues { (_, sessions) ->
            val latestEndpoint = sessions.maxOf { it.endpointChartTime }
            val lastPaddedEnd = sessions.maxOf { it.endpointChartTime + it.chartPadding * 1000 }
            latestEndpoint..lastPaddedEnd
        }

    internal fun resolveSummary(ref: SessionRef): HistorySessionSummary? = indexedByRef[ref]?.summary

    internal fun resolve(ref: SessionRef): Session? = if (isIndexed) {
        indexedByRef[ref]?.let { sessionLoader?.invoke(it) }
    } else {
        sessions.firstOrNull { it.ref == ref }
    }

    internal fun analysis(session: Session, now: Long = builtAt): BatteryStatsRecordAnalysis =
        analysisInput(session, now).analyzer()

    internal class AnalysisInput(
        val session: Session,
        private val healthRows: List<HistorySample> = emptyList(),
        private val precomputedHealth: BatteryHealthReport? = null
    ) {
        fun hasSameData(other: AnalysisInput): Boolean =
            session.ref == other.session.ref &&
                healthRows == other.healthRows &&
                precomputedHealth == other.precomputedHealth

        fun analyzer(): BatteryStatsRecordAnalysis =
            if (precomputedHealth != null) {
                BatteryStatsRecordAnalysis.forSession(session, precomputedHealth)
            } else {
                BatteryStatsRecordAnalysis.forSession(session, healthRows.map(HistorySample::toRecord))
            }
    }

    internal fun analysisInput(session: Session, now: Long): AnalysisInput {
        if (isIndexed) {
            val indexed = indexedByRef[session.ref]
                ?: return AnalysisInput(session, precomputedHealth = BatteryHealthReport())
            val health = healthLoader?.invoke(indexed, now) ?: BatteryHealthReport()
            return AnalysisInput(session, precomputedHealth = health)
        }
        val legacyCutoff = now + legacyClockOffset - HISTORY_WINDOW_SECONDS
        if (!session.usesUtcTime) {
            return AnalysisInput(session, rowsIn(rowRange(legacyCutoff, session.ref.lastTimestamp, 0, legacyEnd)))
        }
        val end = captureRanges[session.endpoint.captureId]!!.first +
            rowsIn(captureRanges.getValue(session.endpoint.captureId)).indexOf(session.endpoint)
        val cutoff = now - HISTORY_WINDOW_SECONDS
        val healthRows = rows.subList(0, end + 1).filter {
            it.percentage in 0..100 && it.timestamp >= if (it.elapsedRealtimeMs == null) legacyCutoff else cutoff
        }
        return AnalysisInput(session, healthRows)
    }

    internal data class ChartInput(
        val baseRows: IntRange,
        val tail: List<HistorySample>,
        val windowStart: Long = Long.MIN_VALUE,
        val windowEnd: Long = Long.MIN_VALUE
    )

    internal fun chartRows(input: ChartInput, summary: HistorySessionSummary? = null): List<HistorySample> {
        if (isIndexed) {
            val indexed = summary?.let { indexedByRef[it.ref] } ?: return emptyList()
            return sliceLoader?.invoke(indexed, input.windowStart, input.windowEnd).orEmpty()
        }
        if (input.baseRows.isEmpty()) return emptyList()
        val raw = rowsIn(input.baseRows)
        if (summary?.usesUtcTime != true || input.windowStart <= input.windowEnd) return raw
        val padding = summary.chartPadding + 60L
        val fromTs = summary.ref.firstTimestamp - padding
        val toTs = summary.ref.lastTimestamp + padding
        return raw.filter { it.timestamp in fromTs..toTs }
    }

    internal fun canUseTail(sample: HistorySample): Boolean =
        sample.sampleId > lastSampleId &&
            sample.chartTime <= (chartBoundsByCapture[sample.captureId]?.last ?: Long.MIN_VALUE)

    internal fun needsRefreshFor(sample: HistorySample): Boolean =
        sample.sampleId > lastSampleId &&
            sample.chartTime < (chartBoundsByCapture[sample.captureId]?.first ?: Long.MIN_VALUE)

    internal fun isModernTailOf(sample: HistorySample, session: Session): Boolean =
        isModernTailOf(sample, session.summary)

    internal fun isModernTailOf(sample: HistorySample, summary: HistorySessionSummary): Boolean {
        if (!summary.usesUtcTime || sample.sampleId <= lastSampleId) return false
        val indexed = indexedByRef[summary.ref] ?: return false
        return sample.captureId == indexed.captureId &&
            sample.chartTime in indexed.endpointChartTime..(indexed.endpointChartTime + indexed.chartPadding * 1000)
    }

    internal fun chartWindow(summary: HistorySessionSummary, now: Long, tailStart: Long?): Pair<Long, Long> {
        val indexed = indexedByRef[summary.ref] ?: return Long.MAX_VALUE to Long.MIN_VALUE
        if (summary.usesUtcTime) {
            val paddingMs = indexed.chartPadding * 1000
            return (indexed.firstChartTime - paddingMs) to (indexed.endpointChartTime + paddingMs)
        }
        val clock = now + legacyClockOffset
        val first = maxOf(summary.ref.firstTimestamp - indexed.chartPadding, clock - HISTORY_WINDOW_SECONDS)
        val last = minOf(summary.ref.lastTimestamp + indexed.chartPadding, clock,
            tailStart?.let { it - 1 } ?: Long.MAX_VALUE)
        return first to last
    }

    internal fun chartBaseRows(session: Session, now: Long, tailStart: Long?): IntRange =
        chartBaseRows(session.summary, now, tailStart)

    internal fun chartBaseRows(summary: HistorySessionSummary, now: Long, tailStart: Long?): IntRange {
        val (first, last) = chartWindow(summary, now, tailStart)
        if (summary.usesUtcTime) {
            val indexed = indexedByRef[summary.ref] ?: return IntRange.EMPTY
            if (first > last) {
                return if (legacyEnd < rows.size) legacyEnd until rows.size else IntRange.EMPTY
            }
            val capture = captureRanges[indexed.captureId] ?: return IntRange.EMPTY
            val sessionBoot = rows.subList(legacyEnd, rows.size)
                .firstOrNull { it.sampleId == indexed.firstSampleId }?.bootCount
                ?.takeIf { it == rows[capture.first].bootCount }
            val hasMixedNullBoot = rows.subList(legacyEnd, rows.size).any {
                it.bootCount == null && it.timestamp in (indexed.minTimestamp - indexed.chartPadding - 60L)..(summary.ref.lastTimestamp + indexed.chartPadding + 60L)
            }
            if (sessionBoot != null && !hasMixedNullBoot) {
                val sameBootStart = captureRanges.values.firstOrNull { rows[it.first].bootCount == sessionBoot }?.first ?: capture.first
                val sameBootEnd = captureRanges.values.lastOrNull { rows[it.first].bootCount == sessionBoot }?.last ?: capture.last
                if (sameBootStart <= sameBootEnd && rows[sameBootStart].chartTime <= rows[sameBootEnd].chartTime) {
                    val startIdx = (sameBootStart..sameBootEnd).firstOrNull {
                        rows[it].bootCount == sessionBoot && rows[it].chartTime >= first
                    } ?: return IntRange.EMPTY
                    val endIdx = (startIdx..sameBootEnd).lastOrNull {
                        rows[it].bootCount == sessionBoot && rows[it].chartTime <= last
                    } ?: return IntRange.EMPTY
                    return startIdx..endIdx
                }
            }
            return rowRange(first, last, capture.first, capture.last + 1)
        }
        if (first > last) return IntRange.EMPTY
        return rowRange(first, last, 0, legacyEnd)
    }

    internal fun matchesChartBase(
        summary: HistorySessionSummary,
        now: Long,
        tailStart: Long?,
        input: ChartInput
    ): Boolean = if (isIndexed) {
        val (windowStart, windowEnd) = chartWindow(summary, now, tailStart)
        windowStart == input.windowStart && windowEnd == input.windowEnd
    } else {
        chartBaseRows(summary, now, tailStart) == input.baseRows
    }

    internal fun chart(session: Session, now: Long = builtAt, tail: List<HistorySample> = emptyList()): HistoryChart {
        val tailStart = tail.firstOrNull()?.timestamp
        val (windowStart, windowEnd) = chartWindow(session.summary, now, tailStart)
        val baseRows = if (isIndexed) IntRange.EMPTY else chartBaseRows(session.summary, now, tailStart)
        return chart(session, ChartInput(baseRows, tail, windowStart, windowEnd))
    }

    internal fun chart(session: Session, input: ChartInput, checkActive: () -> Unit = {}): HistoryChart {
        val nearby = chartRows(input, session.summary)
        val rawContext = if (input.tail.isEmpty()) nearby else nearby + input.tail
        val rawSelected = session.samples + session.endpoint.copy(
            networkType = session.samples.last().networkType)
        val (selected, normalizedContext) = normalizeRebootChartTimes(rawSelected, rawContext)
        val context = if (session.usesUtcTime) {
            normalizedContext.sortedWith(compareBy<HistorySample> { it.chartTime }.thenBy { it.sampleId })
        } else normalizedContext
        val start = context.firstOrNull()?.chartTime ?: selected.first().chartTime
        val end = context.lastOrNull()?.chartTime ?: selected.last().chartTime
        val contextRuns = chartRuns(context, splitNetwork = false).map {
            checkActive()
            simplify(it)
        }
        checkActive()
        val splitNetwork = session.ref.kind == SessionKind.DISCHARGING
        val selectedRuns = chartRuns(selected, splitNetwork = splitNetwork)
            .map {
                checkActive()
                simplify(it)
            }
        return HistoryChart(
            start = start,
            end = end,
            contextRuns = contextRuns,
            selected = selected,
            selectedRuns = selectedRuns,
            splitNetwork = splitNetwork,
            clockSamples = if (session.usesUtcTime) context.ifEmpty { selected } else emptyList()
        )
    }

    private fun rowsIn(range: IntRange): List<HistorySample> =
        if (range.isEmpty()) emptyList() else rows.subList(range.first, range.last + 1)

    private fun normalizeRebootChartTimes(
        selected: List<HistorySample>,
        context: List<HistorySample>
    ): Pair<List<HistorySample>, List<HistorySample>> {
        val all = selected + context
        if (all.none { it.elapsedRealtimeMs != null }) return selected to context
        val distinctBoots = all.mapNotNull { it.bootCount }.distinct()
        val foldsBackward = (1 until selected.size).any {
            selected[it].captureId != selected[it - 1].captureId && selected[it].chartTime < selected[it - 1].chartTime
        }
        if (distinctBoots.size <= 1 && !foldsBackward) return selected to context

        val byCapture = all.distinctBy { Triple(it.sampleId, it.captureId, it.elapsedRealtimeMs) }
            .groupBy { it.captureId }
            .values
            .map { captureSamples ->
                captureSamples.sortedWith(compareBy<HistorySample> { it.elapsedRealtimeMs ?: (it.timestamp * 1000L) }.thenBy { it.sampleId })
            }
            .sortedBy { captureSamples ->
                captureSamples.minOfOrNull { it.sampleId }?.takeIf { it > 0L }
                    ?: captureSamples.first().timestamp
            }
        val remapped = HashMap<Triple<Long, Long, Long?>, Long>(all.size)
        var lastPlotted = Long.MIN_VALUE
        var prevSample: HistorySample? = null
        var segmentOffset = 0L
        for (captureSamples in byCapture) {
            for (sample in captureSamples) {
                val prev = prevSample
                val rawElapsed = sample.elapsedRealtimeMs ?: (sample.timestamp * 1000L)
                if (prev == null) {
                    segmentOffset = 0L
                } else {
                    val prevRaw = prev.elapsedRealtimeMs ?: (prev.timestamp * 1000L)
                    val sameClock = sample.sameMonotonicClock(prev) && rawElapsed >= prevRaw
                    if (!sameClock) {
                        val wallDeltaMs = ((sample.timestamp - prev.timestamp).coerceAtLeast(1L)) * 1000L
                        segmentOffset = (lastPlotted + wallDeltaMs) - rawElapsed
                    }
                }
                val plotted = (rawElapsed + segmentOffset).coerceAtLeast(if (lastPlotted == Long.MIN_VALUE) rawElapsed else lastPlotted)
                remapped[Triple(sample.sampleId, sample.captureId, sample.elapsedRealtimeMs)] = plotted
                lastPlotted = plotted
                prevSample = sample
            }
        }
        fun applyRemap(list: List<HistorySample>) = list.map { sample ->
            val mapped = remapped[Triple(sample.sampleId, sample.captureId, sample.elapsedRealtimeMs)]
            if (mapped != null && sample.elapsedRealtimeMs != null) sample.copy(elapsedRealtimeMs = mapped) else sample
        }
        return applyRemap(selected) to applyRemap(context)
    }

    private fun rowRange(first: Long, last: Long, from: Int, to: Int): IntRange {
        if (first > last) return IntRange.EMPTY
        return lowerBound(first, from, to) until lowerBound(last + 1, from, to)
    }

    private fun lowerBound(time: Long, from: Int, to: Int): Int {
        var lo = from
        var hi = to
        while (lo < hi) {
            val middle = (lo + hi) ushr 1
            if (rows[middle].chartTime < time) lo = middle + 1 else hi = middle
        }
        return lo
    }

    companion object {
        fun build(
            records: List<BatteryStatsItem>,
            now: Long,
            deletedSessions: Set<DeletedSessionKey> = emptySet(),
            legacyNow: Long = now
        ): HistorySnapshot {
            val (legacy, modern) = records.partition { it.elapsedRealtimeMs == null }
            val rows = buildList {
                legacy.asSequence().filter { it.timestamp in (legacyNow - HISTORY_WINDOW_SECONDS)..legacyNow }
                    .sortedBy { it.timestamp }.map(HistorySample::from).forEach(::add)
                modern.asSequence().filter { it.timestamp >= now - HISTORY_WINDOW_SECONDS }
                    .sortedBy { it.sampleId }.groupBy { it.captureId }.values.forEach { capture ->
                        capture.sortedWith(compareBy<BatteryStatsItem> { it.elapsedRealtimeMs }.thenBy { it.sampleId })
                            .mapTo(this, HistorySample::from)
                    }
            }
            val scanner = StreamingSessionScanner(collectSamples = true)
            val sessions = mutableListOf<Session>()
            val indexedSessions = mutableListOf<IndexedHistorySession>()
            for (row in rows) {
                scanner.accept(row)?.let { emitted ->
                    if (!emitted.indexed.summary.isDeleted(deletedSessions)) {
                        indexedSessions.add(emitted.indexed)
                        emitted.session?.let(sessions::add)
                    }
                }
            }
            return HistorySnapshot(
                sessions = sessions,
                indexedSessions = indexedSessions,
                rows = rows,
                builtAt = now,
                legacyNow = legacyNow,
                lastSampleId = rows.maxOfOrNull { it.sampleId } ?: 0L,
                lastCaptureId = rows.lastOrNull()?.captureId,
                lastPowerConnected = rows.lastOrNull()?.powerConnected?.takeIf { it in 0..1 },
                isIndexed = false
            )
        }

        internal fun fromIndex(
            indexedSessions: List<IndexedHistorySession>,
            now: Long,
            legacyNow: Long = now,
            lastSampleId: Long = 0L,
            lastCaptureId: Long? = null,
            lastPowerConnected: Int? = null,
            loadSession: (IndexedHistorySession) -> Session? = { null },
            loadSlice: (IndexedHistorySession, Long, Long) -> List<HistorySample> = { _, _, _ -> emptyList() },
            loadHealth: (IndexedHistorySession, Long) -> BatteryHealthReport = { _, _ -> BatteryHealthReport() }
        ): HistorySnapshot = HistorySnapshot(
            sessions = emptyList(),
            indexedSessions = indexedSessions,
            rows = emptyList(),
            builtAt = now,
            legacyNow = legacyNow,
            lastSampleId = lastSampleId,
            lastCaptureId = lastCaptureId,
            lastPowerConnected = lastPowerConnected,
            isIndexed = true,
            sessionLoader = loadSession,
            sliceLoader = loadSlice,
            healthLoader = loadHealth
        )
    }
}

private fun digest(rows: List<HistorySample>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(value: Int) = Unit
        override fun write(buffer: ByteArray, offset: Int, length: Int) = Unit
    }
    DataOutputStream(BufferedOutputStream(DigestOutputStream(sink, digest))).use { out -> rows.forEach {
        out.writeLong(it.timestamp)
        val name = it.packageName.toByteArray(Charsets.UTF_8)
        out.writeInt(name.size); out.write(name)
        out.writeInt(it.status); out.writeInt(it.percentage); out.writeInt(it.power); out.writeInt(it.temperature)
        out.writeInt(it.networkType); out.writeInt(it.powerConnected); out.writeInt(it.powerEvent); out.writeLong(it.captureId)
        out.writeInt(it.pluggedType)
        val elapsed = it.elapsedRealtimeMs
        if (elapsed != null) {
            out.writeLong(it.sampleId)
            out.writeLong(elapsed)
        }
    } }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun historyTime(rawSeconds: Long, wallClockEncoding: Boolean, zone: TimeZone,
    pattern: String = "MM-dd HH:mm"): String =
    historyFormatter(wallClockEncoding, zone, pattern).format(Date(rawSeconds * 1000))

internal fun historyFormatter(wallClockEncoding: Boolean, zone: TimeZone, pattern: String): SimpleDateFormat =
    SimpleDateFormat(pattern, Locale.getDefault()).apply {
        timeZone = if (wallClockEncoding) TimeZone.getTimeZone("UTC") else zone
    }

internal fun historyRange(start: Long, end: Long, label: (Long, String) -> String): String {
    val sameDay = label(start, "yyyyMMdd") == label(end, "yyyyMMdd")
    return label(start, "M月d日 HH:mm") + "~" + label(end, if (sameDay) "HH:mm" else "M月d日 HH:mm")
}

private fun directedSessionDelta(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): Int =
    if (kind == SessionKind.CHARGING) lastPercentage - firstPercentage else firstPercentage - lastPercentage

internal fun historySessionTitle(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
    if (firstPercentage !in 0..100 || lastPercentage !in 0..100) {
        return if (kind == SessionKind.CHARGING) "充电记录" else "放电记录"
    }
    val delta = directedSessionDelta(kind, firstPercentage, lastPercentage)
    return when {
        delta > 0 -> if (kind == SessionKind.CHARGING) "充入 ${delta}%" else "使用 ${delta}%"
        delta < 0 -> if (kind == SessionKind.CHARGING) "回落 ${-delta}%" else "回升 ${-delta}%"
        else -> if (kind == SessionKind.CHARGING) "充电 0%" else "放电 0%"
    }
}

internal fun historySessionHeadline(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
    if (firstPercentage !in 0..100 || lastPercentage !in 0..100) return "边界电量未采集"
    val delta = directedSessionDelta(kind, firstPercentage, lastPercentage)
    return when {
        delta >= 0 -> if (kind == SessionKind.CHARGING) "充入了${delta}%的电量" else "使用了${delta}%的电量"
        else -> if (kind == SessionKind.CHARGING) "电量回落了${-delta}%" else "电量回升了${-delta}%"
    }
}

private fun historyCalendar(timestamp: Long, wallClockEncoding: Boolean, zone: TimeZone): Calendar =
    Calendar.getInstance(if (wallClockEncoding) TimeZone.getTimeZone("UTC") else zone).apply {
        timeInMillis = timestamp * 1000
    }

private fun Calendar.isSameDay(other: Calendar): Boolean =
    get(Calendar.ERA) == other.get(Calendar.ERA) &&
        get(Calendar.YEAR) == other.get(Calendar.YEAR) &&
        get(Calendar.DAY_OF_YEAR) == other.get(Calendar.DAY_OF_YEAR)

internal fun isSameHistoryDay(
    first: Long, second: Long, wallClockEncoding: Boolean, zone: TimeZone
): Boolean = historyCalendar(first, wallClockEncoding, zone).isSameDay(historyCalendar(second, wallClockEncoding, zone))

private fun Calendar.formatHourMinute(): String = String.format(
    Locale.getDefault(),
    "%02d:%02d",
    get(Calendar.HOUR_OF_DAY),
    get(Calendar.MINUTE)
)

private fun Calendar.formatMonthDayHourMinute(): String = String.format(
    Locale.getDefault(),
    "%d月%d日 %02d:%02d",
    get(Calendar.MONTH) + 1,
    get(Calendar.DAY_OF_MONTH),
    get(Calendar.HOUR_OF_DAY),
    get(Calendar.MINUTE)
)

internal fun historyDayHeading(timestamp: Long, now: Long, wallClockEncoding: Boolean, zone: TimeZone): String {
    val target = historyCalendar(timestamp, wallClockEncoding, zone)
    val today = historyCalendar(now, wallClockEncoding, zone)
    if (target.isSameDay(today)) return "今天"
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (target.isSameDay(yesterday)) return "昨天"
    val month = target.get(Calendar.MONTH) + 1
    val day = target.get(Calendar.DAY_OF_MONTH)
    return if (target.get(Calendar.YEAR) == today.get(Calendar.YEAR)) {
        "${month}月${day}日"
    } else {
        "${target.get(Calendar.YEAR)}年${month}月${day}日"
    }
}

internal fun historySessionTimeRange(start: Long, end: Long, wallClockEncoding: Boolean, zone: TimeZone): String {
    val startCal = historyCalendar(start, wallClockEncoding, zone)
    val endCal = historyCalendar(end, wallClockEncoding, zone)
    if (startCal.isSameDay(endCal)) {
        return "${startCal.formatHourMinute()} ~ ${endCal.formatHourMinute()}"
    }
    val nextDay = (startCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
    if (endCal.isSameDay(nextDay)) {
        return "${startCal.formatHourMinute()} ~ 次日 ${endCal.formatHourMinute()}"
    }
    return "${startCal.formatMonthDayHourMinute()} ~ ${endCal.formatMonthDayHourMinute()}"
}
