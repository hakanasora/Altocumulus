package altocumulus.battery.stats.objects

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Handler
import android.os.Looper
import altocumulus.battery.stats.utils.BatteryDataSQLHelper
import altocumulus.battery.stats.utils.BatteryHealthReport
import altocumulus.battery.stats.utils.BatteryHistoryLoader
import altocumulus.battery.stats.utils.BatteryStatsItem
import altocumulus.battery.stats.utils.DeletedSessionKey
import altocumulus.battery.stats.utils.GetTimeStamp
import altocumulus.battery.stats.utils.HistorySnapshotStore
import java.util.concurrent.Executors
import kotlin.random.Random

object BatteryStatsRecorder {
    @Volatile private var sqlHelper: BatteryDataSQLHelper? = null
    @Volatile private var history: HistorySnapshotStore? = null
    private val writer = Executors.newSingleThreadExecutor()
    private val captureWrites = CaptureWrites()

    @Synchronized
    fun init(context: Context) {
        if (sqlHelper == null) {
            history = BatteryHistoryLoader.get(context)
            sqlHelper = BatteryDataSQLHelper.get(context)
        }
    }

    fun addItem(item: BatteryStatsItem) {
        writer.execute {
            val database = sqlHelper ?: return@execute
            captureWrites.insert(item, database::insert)?.let { history?.committed(it) }
        }
    }

    fun getLatestRecord(): BatteryStatsItem? = sqlHelper?.readLatest()
    internal fun getActiveChargingRecords(): List<BatteryStatsItem> = sqlHelper?.readActiveChargingRecords().orEmpty()
    internal fun getRecentRecords(windowSeconds: Long): List<BatteryStatsItem> =
        sqlHelper?.readRecentRecords(GetTimeStamp(), windowSeconds).orEmpty()
    internal fun getLatestDischargingUsageRecords(windowSeconds: Long): List<BatteryStatsItem> =
        sqlHelper?.readLatestDischargingUsageRecords(GetTimeStamp(), windowSeconds).orEmpty()
    internal fun getLatestDischargingSessionRecords(): List<BatteryStatsItem> =
        sqlHelper?.readLatestDischargingSessionRecords().orEmpty()
    internal fun getLatestChargingSessionRecords(): List<BatteryStatsItem> =
        sqlHelper?.readLatestChargingSessionRecords(GetTimeStamp()).orEmpty()
    internal fun getBatteryHealth(): BatteryHealthReport =
        sqlHelper?.readBatteryHealth(GetTimeStamp()) ?: BatteryHealthReport()
    fun optimize() { writer.execute { sqlHelper?.optimize() } }
    internal fun deleteHistoryData(context: Context, onComplete: (Boolean) -> Unit) {
        mutateHistory(context, clearVisible = true, onComplete = onComplete) { it.deleteAll() }
    }

    /** Hides sessions without removing their samples. Calls [onComplete] on the main thread. */
    internal fun deleteHistorySessions(
        context: Context,
        keys: Collection<DeletedSessionKey>,
        onComplete: (Boolean) -> Unit
    ) {
        if (keys.isEmpty()) {
            Handler(Looper.getMainLooper()).post { onComplete(true) }
            return
        }
        val batch = keys.toList()
        mutateHistory(context, clearVisible = false, deletedKeys = batch, onComplete = onComplete) {
            it.insertDeletedSessions(batch)
        }
    }

    private fun mutateHistory(
        context: Context,
        clearVisible: Boolean,
        deletedKeys: Collection<DeletedSessionKey> = emptyList(),
        onComplete: (Boolean) -> Unit,
        action: (BatteryDataSQLHelper) -> Unit
    ) {
        init(context)
        val store = BatteryHistoryLoader.get(context)
        store.beginMutation(clearVisible = clearVisible)
        writer.execute {
            var succeeded = false
            try {
                action(checkNotNull(sqlHelper))
                succeeded = true
            } catch (e: SQLiteException) {
                e.printStackTrace()
            } finally {
                store.finishMutation(succeeded, deletedKeys)
            }
            Handler(Looper.getMainLooper()).post { onComplete(succeeded) }
        }
    }
}

internal class CaptureWrites {
    private var replacement: Pair<Long, Long>? = null

    fun insert(item: BatteryStatsItem, insert: (BatteryStatsItem) -> BatteryStatsItem?): BatteryStatsItem? {
        val captureId = replacement?.takeIf { it.first == item.captureId }?.second
        val committed = insert(if (captureId == null) item else item.copy(captureId = captureId))
        if (committed == null) {
            replacement = item.captureId to Random.nextLong(1, Long.MAX_VALUE)
        } else if (captureId == null) {
            replacement = null
        }
        return committed
    }
}
