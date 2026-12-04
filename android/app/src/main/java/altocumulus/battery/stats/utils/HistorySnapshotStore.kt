package altocumulus.battery.stats.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.TreeMap

internal class HistorySnapshotStore(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val legacyTime: (Long) -> Long = ::legacyClock,
    private val read: (Long) -> HistoryData
) {
    sealed interface State {
        data object InitialLoading : State
        data object InitialFailure : State
        data class Content(
            val loaded: Loaded,
            val refresh: Refresh,
            val deletedKeys: Set<DeletedSessionKey> = emptySet()
        ) : State {
            val sessions = if (deletedKeys.isEmpty()) loaded.data.sessions else
                loaded.data.sessions.filterNot { it.isDeleted(deletedKeys) }
        }
    }

    enum class Refresh { Fresh, Refreshing, RefreshFailed }

    class Loaded(val data: HistoryData, val readAt: Long) {
        val snapshot: HistorySnapshot get() = data.snapshot
    }

    private sealed interface ReadPhase {
        data object Idle : ReadPhase
        data object Queued : ReadPhase
        data class Reading(val generation: Long, val timestamp: Long) : ReadPhase
    }

    private val mutableState = MutableStateFlow<State>(State.InitialLoading)
    val states = mutableState.asStateFlow()
    private var started = false
    private var generation = 0L
    private var mutationsInProgress = 0
    private var readPhase: ReadPhase = ReadPhase.Idle
    private var expiry: Job? = null
    private val tail = TreeMap<Long, HistorySample>()
    private val modernTail = mutableListOf<HistorySample>()
    private val pendingDeletedKeys = mutableSetOf<DeletedSessionKey>()
    private var nextOverview: PreparedHistoryOverview? = null
    private var lastCommittedCaptureId: Long? = null
    private var lastCommittedPowerConnected: Int? = null
    private var oppositePowerSinceMs: Long? = null

    @Synchronized
    fun warm(): State {
        started = true
        current()
        startRead()
        return states.value
    }

    @Synchronized
    fun current(): State = current(now())

    private fun current(timestamp: Long): State {
        val loaded = freshContent()?.loaded ?: return states.value
        if (timestamp < loaded.readAt || timestamp >= loaded.snapshot.expiresAt ||
            legacyTime(timestamp) - timestamp != loaded.snapshot.legacyClockOffset
        ) {
            invalidate()
        }
        return states.value
    }

    @Synchronized
    fun committed(item: BatteryStatsItem) {
        if (!started || mutationsInProgress != 0) return
        val timestamp = item.timestamp
        val loaded = freshContent()?.loaded
        val loadedAt = loaded?.readAt ?: (readPhase as? ReadPhase.Reading)?.timestamp
        val prevCapture = lastCommittedCaptureId ?: loaded?.snapshot?.lastCaptureId
        val prevConnected = lastCommittedPowerConnected ?: loaded?.snapshot?.lastPowerConnected
        val captureChanged = prevCapture != null && prevCapture != item.captureId
        val settledOppositeFlip = if (
            !captureChanged &&
            prevConnected != null &&
            item.powerConnected in 0..1 &&
            item.powerConnected != prevConnected &&
            item.elapsedRealtimeMs != null
        ) {
            val startMs = oppositePowerSinceMs
            if (startMs == null) {
                oppositePowerSinceMs = item.elapsedRealtimeMs
                false
            } else {
                item.elapsedRealtimeMs - startMs > 5000L
            }
        } else {
            oppositePowerSinceMs = null
            false
        }
        lastCommittedCaptureId = item.captureId
        if (item.powerEvent != 0 || captureChanged || settledOppositeFlip) {
            if (item.powerConnected in 0..1) lastCommittedPowerConnected = item.powerConnected
            oppositePowerSinceMs = null
            invalidate()
        } else {
            if (item.powerConnected in 0..1 && oppositePowerSinceMs == null) {
                lastCommittedPowerConnected = item.powerConnected
            }
            if (item.elapsedRealtimeMs != null) {
                if (loadedAt == null) return
                val sample = HistorySample.from(item)
                when {
                    loaded?.snapshot?.needsRefreshFor(sample) == true -> invalidate()
                    loaded == null || loaded.snapshot.canUseTail(sample) -> modernTail.add(sample)
                }
            } else if (loadedAt != null && timestamp < loadedAt) {
                invalidate()
            } else if (loadedAt != null) {
                val latest = loaded?.snapshot?.chartTailEnd ?: (loadedAt + HISTORY_CHART_MAX_PADDING)
                if (timestamp <= latest) tail[timestamp] = HistorySample.from(item)
            }
        }
    }

    @Synchronized
    fun retentionPruned() {
        if (started) invalidate()
    }

    @Synchronized
    fun beginMutation(clearVisible: Boolean = true) {
        mutationsInProgress++
        invalidate(clearVisible = clearVisible)
    }

    @Synchronized
    fun finishMutation(succeeded: Boolean, deletedKeys: Collection<DeletedSessionKey> = emptyList()) {
        if (succeeded && pendingDeletedKeys.addAll(deletedKeys)) {
            val content = states.value as? State.Content
            if (content != null) mutableState.value = content.copy(deletedKeys = pendingDeletedKeys.toSet())
        }
        mutationsInProgress--
        startRead()
    }

    @Synchronized
    fun isFresh(loaded: Loaded): Boolean = isFresh(loaded, now())

    private fun isFresh(loaded: Loaded, timestamp: Long): Boolean =
        (current(timestamp) as? State.Content)?.let { it.loaded === loaded && it.refresh == Refresh.Fresh } == true

    @Synchronized
    fun resolveSummary(loaded: Loaded, ref: SessionRef): HistorySessionSummary? =
        if (isFresh(loaded)) loaded.snapshot.resolveSummary(ref)?.takeUnless { it.isDeleted(pendingDeletedKeys) }
        else null

    @Synchronized
    fun resolve(loaded: Loaded, ref: SessionRef): Session? =
        if (resolveSummary(loaded, ref) != null) loaded.snapshot.resolve(ref) else null

    @Synchronized
    fun handOff(prepared: PreparedHistoryOverview): Boolean {
        if (!isCurrent(prepared.source)) return false
        nextOverview = prepared
        return true
    }

    @Synchronized
    fun takePreparedOverview(ready: Loaded, ref: SessionRef): PreparedHistoryOverview? {
        val prepared = nextOverview ?: return null
        nextOverview = null
        return prepared.takeIf { it.source.loaded === ready && it.source.summary.ref == ref && isCurrent(it.source) }
    }

    @Synchronized
    fun isCurrent(source: HistoryDetailSource): Boolean {
        val timestamp = now()
        val ready = source.loaded
        if (!isFresh(ready, timestamp)) return false
        val summary = source.summary
        val samples = chartTail(summary, timestamp).iterator()
        val tail = source.input.tail
        val first = if (samples.hasNext()) samples.next() else null
        if (first != tail.firstOrNull()) return false
        if (!ready.snapshot.matchesChartBase(summary, timestamp, first?.timestamp, source.input)) return false
        return tail.asSequence().drop(1).all { samples.hasNext() && it == samples.next() } && !samples.hasNext()
    }

    @Synchronized
    fun chartInput(ready: Loaded, session: Session): HistorySnapshot.ChartInput? =
        chartInput(ready, session.summary)

    @Synchronized
    fun chartInput(ready: Loaded, summary: HistorySessionSummary): HistorySnapshot.ChartInput? {
        val timestamp = now()
        if (!isFresh(ready, timestamp)) return null
        val samples = chartTail(summary, timestamp).toList()
        val tailStart = samples.firstOrNull()?.timestamp
        val (windowStart, windowEnd) = ready.snapshot.chartWindow(summary, timestamp, tailStart)
        val baseRows = if (ready.snapshot.isIndexed) {
            IntRange.EMPTY
        } else {
            ready.snapshot.chartBaseRows(summary, timestamp, tailStart)
        }
        return HistorySnapshot.ChartInput(baseRows, samples, windowStart, windowEnd)
    }

    private fun chartTail(summary: HistorySessionSummary, timestamp: Long): Collection<HistorySample> {
        if (summary.usesUtcTime) {
            val snapshot = (states.value as State.Content).loaded.snapshot
            return modernTail.filter { snapshot.isModernTailOf(it, summary) }
        }
        val first = maxOf(summary.ref.lastTimestamp + 1, timestamp - HISTORY_WINDOW_SECONDS)
        val last = minOf(summary.ref.lastTimestamp + summary.chartPadding, timestamp)
        return if (first <= last) tail.subMap(first, true, last, true).values else emptyList()
    }

    private fun freshContent(): State.Content? =
        (states.value as? State.Content)?.takeIf { it.refresh == Refresh.Fresh }

    private fun invalidate(clearVisible: Boolean = false) {
        generation++
        expiry?.cancel()
        expiry = null
        if (readPhase is ReadPhase.Reading) readPhase = ReadPhase.Queued
        tail.clear()
        modernTail.clear()
        nextOverview = null
        val content = states.value as? State.Content
        mutableState.value = if (clearVisible || content == null) State.InitialLoading else
            content.copy(refresh = Refresh.Refreshing)
        startRead()
    }

    private fun startRead() {
        if (!started || mutationsInProgress != 0 || readPhase != ReadPhase.Idle || freshContent() != null) return
        readPhase = ReadPhase.Queued
        val content = states.value as? State.Content
        mutableState.value = content?.copy(refresh = Refresh.Refreshing) ?: State.InitialLoading
        scope.launch {
            while (true) {
                val request = synchronized(this@HistorySnapshotStore) {
                    if (mutationsInProgress != 0) {
                        readPhase = ReadPhase.Idle
                        return@launch
                    }
                    ReadPhase.Reading(generation, now()).also { readPhase = it }
                }
                val (version, timestamp) = request
                val data = try {
                    read(timestamp)
                } catch (cancelled: CancellationException) {
                    synchronized(this@HistorySnapshotStore) {
                        readPhase = ReadPhase.Idle
                        tail.clear()
                        modernTail.clear()
                    }
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                synchronized(this@HistorySnapshotStore) {
                    if (version == generation) {
                        val currentTime = now()
                        if (data == null) {
                            tail.clear()
                            modernTail.clear()
                            val visible = states.value as? State.Content
                            mutableState.value = visible?.copy(refresh = Refresh.RefreshFailed) ?: State.InitialFailure
                        } else if (
                            currentTime in timestamp until data.snapshot.expiresAt &&
                            legacyTime(currentTime) - currentTime == data.snapshot.legacyClockOffset &&
                            modernTail.none(data.snapshot::needsRefreshFor)
                        ) {
                            tail.tailMap(data.snapshot.chartTailEnd, false).clear()
                            modernTail.retainAll(data.snapshot::canUseTail)
                            pendingDeletedKeys.clear()
                            mutableState.value = State.Content(Loaded(data, timestamp), Refresh.Fresh)
                            scheduleExpiry(data.snapshot.expiresAt)
                        } else {
                            readPhase = ReadPhase.Queued
                            tail.clear()
                            modernTail.clear()
                            return@synchronized
                        }
                        readPhase = ReadPhase.Idle
                        return@launch
                    }
                }
            }
        }
    }

    private fun scheduleExpiry(expiresAt: Long) {
        if (expiresAt == Long.MAX_VALUE) return
        expiry = scope.launch {
            while (true) {
                val remaining = expiresAt - now()
                if (remaining <= 0) break
                delay(remaining * 1000)
            }
            current()
        }
    }
}
