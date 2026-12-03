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
    val elapsedRealtimeMs: Long? = null
) {
    internal val chartTime: Long get() = elapsedRealtimeMs ?: timestamp

    internal fun millisSince(previous: HistorySample): Long =
        sampleIntervalMs(previous.timestamp, previous.captureId, previous.elapsedRealtimeMs,
            timestamp, captureId, elapsedRealtimeMs)

    fun toRecord() = BatteryStatsItem(timestamp, packageName, status, percentage, power, temperature,
        networkType, powerConnected, powerEvent, captureId, pluggedType, sampleId, elapsedRealtimeMs)
    companion object {
        fun from(row: BatteryStatsItem) = HistorySample(row.timestamp, row.packageName,
            row.batteryStatus, row.batteryPercentage, row.batteryPower, row.batteryTemperature,
            row.networkType, row.powerConnected, row.powerEvent, row.captureId, row.pluggedType,
            row.sampleId, row.elapsedRealtimeMs)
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
    fun isDeleted(keys: Set<DeletedSessionKey>): Boolean =
        keys.isNotEmpty() && (deletionKey in keys || ref.toDeletedKey() in keys)
}

internal val HistorySessionSummary.chartPadding: Long
    get() = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)

internal val HistorySessionSummary.isShortZeroChange: Boolean
    get() = firstPercentage == lastPercentage && duration < 10 * 60L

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

internal class StreamingSessionScanner(private val collectSamples: Boolean = false) {
    data class EmittedSession(
        val indexed: IndexedHistorySession,
        val session: Session?
    )

    private var candidate = mutableListOf<HistorySample>()
    private var unconfirmedPowerChange: HistorySample? = null
    private var matchingSampleSeen = false

    val openSessionStartSampleId: Long?
        get() = candidate.firstOrNull()?.sampleId

    fun accept(row: HistorySample): EmittedSession? {
        val first = candidate.firstOrNull()
        if (first != null && (first.captureId != row.captureId ||
            (first.elapsedRealtimeMs == null) != (row.elapsedRealtimeMs == null))
        ) {
            candidate.clear()
            unconfirmedPowerChange = null
            matchingSampleSeen = false
        }
        val opening = candidate.firstOrNull()
        val connected = opening?.powerConnected
        val eventState = when (row.powerEvent) { 1 -> 1; 2 -> 0; else -> null }
        val usableLevel = row.elapsedRealtimeMs == null || row.percentage in 0..100
        val pending = unconfirmedPowerChange
        var emitted: EmittedSession? = null
        if (eventState != null && row.powerConnected == eventState && usableLevel) {
            if (opening != null && connected != eventState &&
                (pending == null || row.millisSince(pending) in 0L..POWER_BROADCAST_SETTLE_MS)
            ) {
                val samples = candidate.toList()
                val sessionKind = if (connected == 1) SessionKind.CHARGING else SessionKind.DISCHARGING
                val ref = SessionRef(
                    sessionKind,
                    opening.timestamp,
                    row.timestamp,
                    samples.size,
                    digest(samples),
                    digest(listOf(opening)),
                    digest(listOf(row)),
                    SessionBoundary.STATE_CHANGE,
                    SessionBoundary.STATE_CHANGE
                )
                val duration = row.millisSince(opening) / 1000
                val usesUtcTime = row.elapsedRealtimeMs != null
                val chartPadding = (duration / 4).coerceIn(1L, HISTORY_CHART_MAX_PADDING)
                val summary = HistorySessionSummary(
                    ref = ref,
                    firstPercentage = opening.percentage,
                    lastPercentage = row.percentage,
                    chargeSource = chargeSourceFromSamples(sessionKind, samples),
                    duration = duration,
                    usesUtcTime = usesUtcTime,
                    deletionKey = ref.toBoundaryDeletionKey(opening.sampleId, row.sampleId)
                )
                val indexed = IndexedHistorySession(
                    summary = summary,
                    minTimestamp = minOf(row.timestamp, samples.minOf { it.timestamp }),
                    captureId = row.captureId,
                    firstSampleId = opening.sampleId,
                    endpointSampleId = row.sampleId,
                    firstChartTime = opening.chartTime,
                    endpointChartTime = row.chartTime,
                    chartPadding = chartPadding
                )
                val session = if (collectSamples) Session(ref, samples, row) else null
                emitted = EmittedSession(indexed, session)
            }
            if (connected != eventState || pending != null) {
                candidate = mutableListOf(row)
                matchingSampleSeen = false
            } else {
                candidate.add(row)
            }
            unconfirmedPowerChange = null
        } else if (opening == null || !usableLevel || row.powerConnected !in 0..1 || eventState != null) {
            candidate.clear()
            unconfirmedPowerChange = null
            matchingSampleSeen = false
        } else if (row.powerConnected == connected) {
            if (pending == null || !matchingSampleSeen && row.millisSince(opening) in 0L..POWER_BROADCAST_SETTLE_MS) {
                candidate.add(row)
                matchingSampleSeen = true
            } else {
                candidate.clear()
                matchingSampleSeen = false
            }
            unconfirmedPowerChange = null
        } else if (row.elapsedRealtimeMs == null) {
            candidate.clear()
            matchingSampleSeen = false
        } else if (pending == null) {
            unconfirmedPowerChange = row
        }
        return emitted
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
        if (!isIndexed) return rowsIn(input.baseRows)
        val indexed = summary?.let { indexedByRef[it.ref] } ?: return emptyList()
        return sliceLoader?.invoke(indexed, input.windowStart, input.windowEnd).orEmpty()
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
        if (first > last) return IntRange.EMPTY
        if (summary.usesUtcTime) {
            val indexed = indexedByRef[summary.ref] ?: return IntRange.EMPTY
            val capture = captureRanges[indexed.captureId] ?: return IntRange.EMPTY
            return rowRange(first, last, capture.first, capture.last + 1)
        }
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
        val context = if (input.tail.isEmpty()) nearby else if (session.usesUtcTime) {
            (nearby + input.tail).sortedBy { it.chartTime }
        } else nearby + input.tail
        val selected = session.samples + session.endpoint.copy(
            networkType = session.samples.last().networkType)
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
                isIndexed = false
            )
        }

        internal fun fromIndex(
            indexedSessions: List<IndexedHistorySession>,
            now: Long,
            legacyNow: Long = now,
            lastSampleId: Long = 0L,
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

internal fun appUsedPercentage(report: BatteryStatsReport, screen: ScreenPowerStats): Double? {
    val appPower = report.averagePower ?: return null
    val screenPower = screen.averagePower ?: return null
    val denominator = screenPower.toDouble() * screen.duration
    if (denominator <= 0) return null
    return appPower.toDouble() * report.duration / denominator * screen.usedPercentage
}

internal fun historyRange(start: Long, end: Long, label: (Long, String) -> String): String {
    val sameDay = label(start, "yyyyMMdd") == label(end, "yyyyMMdd")
    return label(start, "M月d日 HH:mm") + "~" + label(end, if (sameDay) "HH:mm" else "M月d日 HH:mm")
}

private fun directedSessionDelta(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): Int =
    if (kind == SessionKind.CHARGING) lastPercentage - firstPercentage else firstPercentage - lastPercentage

internal fun historySessionTitle(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
    val delta = directedSessionDelta(kind, firstPercentage, lastPercentage)
    return when {
        delta > 0 -> if (kind == SessionKind.CHARGING) "充入 ${delta}%" else "使用 ${delta}%"
        delta < 0 -> if (kind == SessionKind.CHARGING) "回落 ${-delta}%" else "回升 ${-delta}%"
        else -> if (kind == SessionKind.CHARGING) "充电 0%" else "放电 0%"
    }
}

internal fun historySessionHeadline(kind: SessionKind, firstPercentage: Int, lastPercentage: Int): String {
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
