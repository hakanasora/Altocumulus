package altocumulus.battery.stats.utils

import android.content.Context
import android.os.Trace
import altocumulus.battery.stats.widgets.AppDisplay
import altocumulus.battery.stats.widgets.CurrentDeviceInfo
import altocumulus.battery.stats.widgets.currentDeviceInfo
import altocumulus.battery.stats.widgets.resolveAppDisplay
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

internal data class PreparedHistoryAnalysis(
    val input: HistorySnapshot.AnalysisInput,
    val capacityMah: Int,
    val report: HistoryAnalysis
)

internal sealed interface HistoryAnalysis {
    data class Charging(val report: ChargingAnalysisReport, val device: CurrentDeviceInfo,
        val continuous: Boolean) : HistoryAnalysis
    data class Discharging(val report: PowerConsumptionReport, val apps: Map<String, AppDisplay>) : HistoryAnalysis
}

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

internal fun prepareHistoryAnalysis(
    context: Context,
    input: HistorySnapshot.AnalysisInput,
    previous: PreparedHistoryAnalysis?
): PreparedHistoryAnalysis {
    val device = currentDeviceInfo(context)
    if (previous != null && input.hasSameData(previous.input)) {
        when (val cached = previous.report) {
            is HistoryAnalysis.Charging -> return PreparedHistoryAnalysis(input, device.capacityMah, cached.copy(device = device))
            is HistoryAnalysis.Discharging -> if (device.capacityMah == previous.capacityMah) {
                return previous.copy(input = input)
            }
        }
    }
    val analyzer = input.analyzer()
    val session = input.session
    val report = when (session.ref.kind) {
        SessionKind.CHARGING -> {
            val continuous = (1 until session.samples.size).all { index ->
                session.samples[index].millisSince(session.samples[index - 1]) <= HISTORY_GAP_SECONDS * 1000
            }
            HistoryAnalysis.Charging(analyzer.analyzeCharging(), device, continuous)
        }
        SessionKind.DISCHARGING -> {
            val report = analyzer.analyzePowerConsumption(device.capacityMah)
            HistoryAnalysis.Discharging(report, report.appStats.keys.associateWith { resolveAppDisplay(context, it) })
        }
    }
    return PreparedHistoryAnalysis(input, device.capacityMah, report)
}

internal inline fun <T> historyTrace(name: String, block: () -> T): T {
    Trace.beginSection(name)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}
