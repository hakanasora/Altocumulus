package altocumulus.battery.stats.utils

import android.content.Context
import android.os.Trace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class HistoryDetailSource(
    val loaded: HistorySnapshotStore.Loaded,
    val summary: HistorySessionSummary,
    val input: HistorySnapshot.ChartInput,
    private val resolvedSession: Session? = null
) {
    constructor(
        loaded: HistorySnapshotStore.Loaded,
        session: Session,
        input: HistorySnapshot.ChartInput
    ) : this(loaded, session.summary, input, session)

    val session: Session
        get() = resolvedSession ?: checkNotNull(loaded.snapshot.resolve(summary.ref)) {
            "Session missing for ${summary.ref}"
        }

    fun hasSameData(other: HistoryDetailSource): Boolean =
        summary.ref == other.summary.ref &&
            input.tail == other.input.tail &&
            if (loaded === other.loaded) {
                input.baseRows == other.input.baseRows &&
                    input.windowStart == other.input.windowStart &&
                    input.windowEnd == other.input.windowEnd
            } else {
                loaded.snapshot.chartRows(input, summary) == other.loaded.snapshot.chartRows(other.input, other.summary)
            }
}

internal data class PreparedHistoryOverview(val source: HistoryDetailSource, val chart: HistoryChart)

internal object BatteryHistoryLoader {
    private var store: HistorySnapshotStore? = null

    @Synchronized
    fun get(context: Context): HistorySnapshotStore {
        val appContext = context.applicationContext
        return store ?: HistorySnapshotStore(CoroutineScope(SupervisorJob() + Dispatchers.IO), ::GetTimeStamp) { now ->
            val snapshot = historyTrace("History SQLite") {
                BatteryDataSQLHelper.get(appContext).readHistoryIndexedSnapshot(now)
            }
            HistoryData(snapshot)
        }.also { store = it }
    }
}

internal suspend fun HistorySnapshotStore.prepareOverview(
    ready: HistorySnapshotStore.Loaded, ref: SessionRef
): PreparedHistoryOverview? = try {
    withContext(Dispatchers.IO) {
        val summary = resolveSummary(ready, ref) ?: return@withContext null
        val input = chartInput(ready, summary) ?: return@withContext null
        val session = resolve(ready, ref) ?: return@withContext null
        val source = HistoryDetailSource(ready, session, input)
        PreparedHistoryOverview(source, source.loadChart { ensureActive() })
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal fun HistoryDetailSource.loadChart(checkActive: () -> Unit): HistoryChart =
    historyTrace("History curve") { loaded.snapshot.chart(session, input, checkActive) }

internal inline fun <T> historyTrace(name: String, block: () -> T): T {
    Trace.beginSection(name)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}
