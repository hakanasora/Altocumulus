package altocumulus.battery.stats.utils

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.BatteryManager
import android.os.SystemClock
import android.util.AtomicFile
import androidx.core.database.sqlite.transaction
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

class BatteryDataSQLHelper(context: Context) :
    SQLiteOpenHelper(context, "battery_data.db", null, DATABASE_VERSION) {

    companion object {
        private const val DATABASE_VERSION = 5
        private const val INDEX_SCHEMA_VERSION = 10
        private const val ACTIVE_CHARGING_PAGE_SIZE = 256
        private const val BACKWARD_PAGE_SIZE = 512
        private const val INDEX_SCAN_CHUNK_SIZE = 4096
        private var instance: BatteryDataSQLHelper? = null

        @Synchronized
        internal fun get(context: Context): BatteryDataSQLHelper =
            instance ?: BatteryDataSQLHelper(context.applicationContext).also { instance = it }
    }

    private val appContext = context.applicationContext
    private val indexSyncLock = Any()
    private val tableName = "BatteryData"
    private val deletedTableName = "DeletedHistorySessions"
    private val sessionIndexTableName = "HistorySessionIndex"
    private val healthIndexTableName = "BatteryHealthIndex"
    private val indexMetaTableName = "HistoryIndexMeta"
    private val retentionOwner by lazy {
        val marker = AtomicFile(File(appContext.noBackupFilesDir, "battery-retention-owner"))
        try {
            marker.readFully().decodeToString()
        } catch (_: FileNotFoundException) {
            val owner = UUID.randomUUID().toString()
            val stream = marker.startWrite()
            try {
                stream.write(owner.encodeToByteArray())
                marker.finishWrite(stream)
            } catch (e: Exception) {
                marker.failWrite(stream)
                throw e
            }
            owner
        }
    }
    private val columns = arrayOf("timestamp", "packageName", "batteryStatus", "batteryPercentage",
        "batteryPower", "batteryTemperature", "networkType", "powerConnected", "powerEvent",
        "captureId", "pluggedType", "sampleId", "elapsedRealtimeMs", "bootCount")
    private val deletedColumns = arrayOf("sessionKind", "firstTimestamp", "lastTimestamp", "digest")

    private data class IndexMeta(
        val schemaVersion: Int,
        val lastProcessedSampleId: Long,
        val openSessionStartSampleId: Long?,
        val openSessionStartBoundary: SessionBoundary?,
        val openHealthStartSampleId: Long?,
        val hasLegacyRows: Boolean
    )

    override fun onCreate(dataBase: SQLiteDatabase?) {
        if (dataBase != null) {
            createTable(dataBase)
            createDeletedTable(dataBase)
            createDerivedIndexTables(dataBase)
        }
    }

    override fun onUpgrade(dataBase: SQLiteDatabase?, oldVersion: Int, newVersion: Int) {
        if (dataBase == null) return
        if (oldVersion < 4) {
            if (!tableExists(dataBase, tableName)) {
                createTable(dataBase)
            } else {
                val existingColumns = dataBase.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
                }
                val migrations = mapOf(
                    "networkType" to 0,
                    "powerConnected" to -1,
                    "powerEvent" to 0,
                    "captureId" to 0,
                    "pluggedType" to 0
                )
                for ((name, default) in migrations) {
                    if (name !in existingColumns) {
                        dataBase.execSQL("ALTER TABLE $tableName ADD COLUMN $name INTEGER NOT NULL DEFAULT $default")
                    }
                }
                dataBase.execSQL("ALTER TABLE $tableName RENAME TO BatteryDataLegacy")
                createTable(dataBase)
                val legacyColumns = columns.take(11).joinToString()
                dataBase.execSQL(
                    "INSERT INTO $tableName ($legacyColumns) SELECT $legacyColumns FROM BatteryDataLegacy ORDER BY timestamp"
                )
                dataBase.execSQL("DROP TABLE BatteryDataLegacy")
            }
        } else if (!tableExists(dataBase, tableName)) {
            createTable(dataBase)
        }
        createDeletedTable(dataBase)
        createDerivedIndexTables(dataBase)
    }

    private fun createTable(dataBase: SQLiteDatabase) {
        val createTableEntries = """
            CREATE TABLE IF NOT EXISTS ${tableName} (
                sampleId INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp INTEGER NOT NULL,
                packageName TEXT NOT NULL,
                batteryStatus INTEGER NOT NULL,
                batteryPercentage INTEGER NOT NULL,
                batteryPower INTEGER NOT NULL,
                batteryTemperature INTEGER NOT NULL,
                networkType INTEGER NOT NULL DEFAULT 0,
                powerConnected INTEGER NOT NULL DEFAULT -1,
                powerEvent INTEGER NOT NULL DEFAULT 0,
                captureId INTEGER NOT NULL DEFAULT 0,
                pluggedType INTEGER NOT NULL DEFAULT 0,
                elapsedRealtimeMs INTEGER,
                bootCount INTEGER
            )
        """.trimIndent()

        dataBase.execSQL(createTableEntries)
        dataBase.execSQL("CREATE INDEX IF NOT EXISTS BatteryDataTimestamp ON $tableName(timestamp)")
    }

    fun createDeletedTable(dataBase: SQLiteDatabase) {
        val createDeletedEntries = """
            CREATE TABLE IF NOT EXISTS ${deletedTableName} (
                sessionKind TEXT NOT NULL,
                firstTimestamp INTEGER NOT NULL,
                lastTimestamp INTEGER NOT NULL,
                digest TEXT NOT NULL,
                PRIMARY KEY (sessionKind, firstTimestamp, lastTimestamp, digest)
            )
        """.trimIndent()

        dataBase.execSQL(createDeletedEntries)
    }

    private fun createDerivedIndexTables(dataBase: SQLiteDatabase) {
        dataBase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $sessionIndexTableName (
                sessionKind TEXT NOT NULL,
                firstTimestamp INTEGER NOT NULL,
                lastTimestamp INTEGER NOT NULL,
                sampleCount INTEGER NOT NULL,
                digest TEXT NOT NULL,
                previousDigest TEXT,
                followingDigest TEXT,
                startBoundary TEXT NOT NULL,
                endBoundary TEXT NOT NULL,
                firstPercentage INTEGER NOT NULL,
                lastPercentage INTEGER NOT NULL,
                chargeSource TEXT NOT NULL,
                duration INTEGER NOT NULL,
                usesUtcTime INTEGER NOT NULL,
                minTimestamp INTEGER NOT NULL,
                captureId INTEGER NOT NULL,
                firstSampleId INTEGER NOT NULL,
                endpointSampleId INTEGER NOT NULL,
                firstChartTime INTEGER NOT NULL,
                endpointChartTime INTEGER NOT NULL,
                chartPadding INTEGER NOT NULL,
                PRIMARY KEY (sessionKind, firstTimestamp, lastTimestamp, digest)
            )
            """.trimIndent()
        )
        dataBase.execSQL(
            "CREATE INDEX IF NOT EXISTS HistorySessionIndexMinTimestamp ON $sessionIndexTableName(minTimestamp)"
        )
        dataBase.execSQL(
            "CREATE INDEX IF NOT EXISTS HistorySessionIndexLastTimestamp ON $sessionIndexTableName(lastTimestamp)"
        )
        dataBase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $healthIndexTableName (
                startSampleId INTEGER PRIMARY KEY,
                endSampleId INTEGER NOT NULL,
                startTimestamp INTEGER NOT NULL,
                endTimestamp INTEGER NOT NULL,
                usesUtcTime INTEGER NOT NULL,
                chargedPercentage INTEGER NOT NULL,
                chargedCapacity INTEGER NOT NULL
            )
            """.trimIndent()
        )
        dataBase.execSQL(
            "CREATE INDEX IF NOT EXISTS BatteryHealthIndexEndTimestamp ON $healthIndexTableName(endTimestamp)"
        )
        dataBase.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $indexMetaTableName (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                schemaVersion INTEGER NOT NULL,
                lastProcessedSampleId INTEGER NOT NULL,
                openSessionStartSampleId INTEGER,
                openSessionStartBoundary TEXT,
                openHealthStartSampleId INTEGER,
                hasLegacyRows INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        val metaColumns = dataBase.rawQuery("PRAGMA table_info($indexMetaTableName)", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        if ("openSessionStartBoundary" !in metaColumns) {
            dataBase.execSQL("ALTER TABLE $indexMetaTableName ADD COLUMN openSessionStartBoundary TEXT")
        }
    }

    private fun retentionSampleFloor(database: SQLiteDatabase): Long {
        val owner = retentionOwner
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS RetentionOwner (" +
                "id INTEGER PRIMARY KEY CHECK (id = 1), owner TEXT NOT NULL, sampleFloor INTEGER NOT NULL)"
        )
        database.rawQuery("SELECT owner, sampleFloor FROM RetentionOwner WHERE id = 1", null).use { cursor ->
            if (cursor.moveToFirst() && cursor.getString(0) == owner) return cursor.getLong(1)
        }
        val sampleFloor = database.rawQuery("SELECT COALESCE(MAX(sampleId), 0) FROM $tableName", null).use {
            it.moveToFirst()
            it.getLong(0)
        }
        database.execSQL("INSERT OR REPLACE INTO RetentionOwner VALUES (1, ?, ?)", arrayOf<Any>(owner, sampleFloor))
        return sampleFloor
    }

    fun optimize(): Boolean {
        var removedSamples = false
        try {
            val dataBase = writableDatabase
            val bootCount = currentBootCount(appContext)
            if (bootCount != null) {
                val elapsedMs = SystemClock.elapsedRealtime()
                removedSamples = dataBase.transaction {
                    val sampleFloor = retentionSampleFloor(this)
                    val cutoff = historyRetentionCutoff(bootCount, elapsedMs) ?: rawQuery(
                        "SELECT bootCount, MAX(elapsedRealtimeMs) FROM $tableName " +
                            "WHERE sampleId > ? AND bootCount < ? AND elapsedRealtimeMs > 0 GROUP BY bootCount ORDER BY bootCount DESC",
                        arrayOf(sampleFloor.toString(), bootCount.toString())
                    ).use { cursor ->
                        val observedOlderBootElapsedTimes = sequence {
                            while (cursor.moveToNext()) yield(cursor.getInt(0) to cursor.getLong(1))
                        }
                        historyRetentionCutoff(bootCount, elapsedMs, observedOlderBootElapsedTimes)
                    } ?: return@transaction false

                    val expired = "sampleId > ? AND (bootCount < ? OR (bootCount = ? AND elapsedRealtimeMs < ?))"
                    val args = arrayOf(sampleFloor.toString(), cutoff.bootCount.toString(),
                        cutoff.bootCount.toString(), cutoff.elapsedMs.toString())
                    if (delete(tableName, expired, args) == 0) return@transaction false

                    val expiredSession = "NOT EXISTS (SELECT 1 FROM $tableName WHERE sampleId = $sessionIndexTableName.firstSampleId) OR " +
                        "NOT EXISTS (SELECT 1 FROM $tableName WHERE sampleId = $sessionIndexTableName.endpointSampleId)"
                    delete(deletedTableName, """
                        EXISTS (SELECT 1 FROM $sessionIndexTableName
                            WHERE sessionKind = $deletedTableName.sessionKind
                            AND firstTimestamp = $deletedTableName.firstTimestamp
                            AND lastTimestamp = $deletedTableName.lastTimestamp
                            AND (digest = $deletedTableName.digest OR
                                 ('$BOUNDARY_DELETION_PREFIX' || firstSampleId || ':' || endpointSampleId) = $deletedTableName.digest)
                            AND ($expiredSession))
                    """.trimIndent(), null)
                    delete(sessionIndexTableName, expiredSession, null)
                    delete(healthIndexTableName,
                        "NOT EXISTS (SELECT 1 FROM $tableName WHERE sampleId = $healthIndexTableName.startSampleId) OR " +
                            "NOT EXISTS (SELECT 1 FROM $tableName WHERE sampleId = $healthIndexTableName.endSampleId)", null)
                    delete(indexMetaTableName, null, null)
                    true
                }
            }
            syncDerivedIndex(dataBase)
            dataBase.execSQL("PRAGMA synchronous = NORMAL")
            dataBase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
            dataBase.execSQL("PRAGMA optimize")
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return removedSamples
    }

    fun insert(item: BatteryStatsItem): BatteryStatsItem? {
        return try {
            val contentValues = ContentValues()
            contentValues.apply {
                put("timestamp", item.timestamp)
                put("packageName", item.packageName)
                put("batteryStatus", item.batteryStatus)
                put("batteryPercentage", item.batteryPercentage)
                put("batteryPower", item.batteryPower)
                put("batteryTemperature", item.batteryTemperature)
                put("networkType", item.networkType)
                put("powerConnected", item.powerConnected)
                put("powerEvent", item.powerEvent)
                put("captureId", item.captureId)
                put("pluggedType", item.pluggedType)
                put("elapsedRealtimeMs", item.elapsedRealtimeMs)
                put("bootCount", item.bootCount)
            }
            val sampleId = writableDatabase.insertOrThrow(tableName, null, contentValues)
            item.copy(sampleId = sampleId)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun insertDeletedSessions(keys: Collection<DeletedSessionKey>) {
        if (keys.isEmpty()) return
        val dataBase = writableDatabase
        createDeletedTable(dataBase)
        dataBase.transaction {
            for (key in keys) {
                execSQL(
                    "INSERT OR IGNORE INTO $deletedTableName (sessionKind, firstTimestamp, lastTimestamp, digest) VALUES (?, ?, ?, ?)",
                    arrayOf<Any>(key.kind.name, key.firstTimestamp, key.lastTimestamp, key.digest)
                )
            }
        }
    }

    fun readAll(): MutableList<BatteryStatsItem>? {
        try {
            val records: MutableList<BatteryStatsItem> = mutableListOf()
            readableDatabase.query(
                tableName,
                columns,
                null,
                null,
                null,
                null,
                "sampleId ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = cursor.toRecord()
                    records.add(item)
                }
            }
            return records
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun readLatest(database: SQLiteDatabase): BatteryStatsItem? =
        database.query(tableName, columns, null, null, null, null, "sampleId DESC", "1").use { cursor ->
            if (cursor.moveToFirst()) cursor.toRecord() else null
        }

    fun readLatest(): BatteryStatsItem? = try {
        readLatest(readableDatabase)
    } catch (e: Exception) {
        e.printStackTrace()
        null
    }

    internal fun readActiveChargingRecords(): List<BatteryStatsItem> = try {
        val records = mutableListOf<BatteryStatsItem>()
        val database = readableDatabase
        while (true) {
            val before = records.lastOrNull()
            val more = database.query(
                tableName, columns, before?.let { "sampleId < ?" },
                before?.let { arrayOf(it.sampleId.toString()) }, null, null,
                "sampleId DESC", ACTIVE_CHARGING_PAGE_SIZE.toString()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = cursor.toRecord()
                    val next = records.lastOrNull()
                    if (!item.isActiveChargingSample() ||
                        next != null && !item.isInContinuousRunWith(next)
                    ) return@use false
                    records.add(item)
                }
                cursor.count == ACTIVE_CHARGING_PAGE_SIZE
            }
            if (!more) break
        }
        records.asReversed()
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    internal fun readRecentRecords(now: Long, windowSeconds: Long): List<BatteryStatsItem> = try {
        readRecentRecords(readableDatabase, now, windowSeconds)
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    private fun readRecentRecords(database: SQLiteDatabase, now: Long, windowSeconds: Long): List<BatteryStatsItem> {
        val cutoff = now - windowSeconds
        val legacyNow = legacyClock(now)
        val legacyCutoff = legacyNow - windowSeconds
        val minCutoff = minOf(legacyCutoff, cutoff)
        return database.query(
            tableName,
            columns,
            "timestamp >= ? AND ((elapsedRealtimeMs IS NULL AND timestamp BETWEEN ? AND ?) OR (elapsedRealtimeMs IS NOT NULL AND timestamp >= ?))",
            arrayOf(minCutoff.toString(), legacyCutoff.toString(), legacyNow.toString(), cutoff.toString()),
            null,
            null,
            "sampleId ASC"
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toRecord()) }
        }
    }

    internal fun readLatestDischargingSessionRecords(): List<BatteryStatsItem> = try {
        val database = readableDatabase
        val result = mutableListOf<BatteryStatsItem>()
        var cursorSampleId: Long? = null
        var sawDischarging = false
        while (true) {
            var reachedStop = false
            val pageCount = database.query(
                tableName,
                columns,
                cursorSampleId?.let { "sampleId < ?" },
                cursorSampleId?.let { arrayOf(it.toString()) },
                null,
                null,
                "sampleId DESC",
                BACKWARD_PAGE_SIZE.toString()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val item = cursor.toRecord()
                    cursorSampleId = item.sampleId
                    if (item.isDischarging()) {
                        sawDischarging = true
                        result.add(item)
                    } else if (sawDischarging) {
                        reachedStop = true
                        break
                    }
                }
                cursor.count
            }
            if (reachedStop || pageCount < BACKWARD_PAGE_SIZE) break
        }
        result.asReversed()
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    internal fun readLatestChargingSessionRecords(now: Long): List<BatteryStatsItem> {
        return try {
            val active = readActiveChargingRecords()
            val activeLatest = active.lastOrNull()
            if (active.size > 10 && activeLatest != null) {
                val clock = if (activeLatest.elapsedRealtimeMs == null) legacyClock(now) else now
                if (clock - activeLatest.timestamp in 0L..HISTORY_GAP_SECONDS) {
                    return active
                }
            }
            val database = readableDatabase
            var fallback: List<BatteryStatsItem> = emptyList()
            val currentRunDesc = mutableListOf<BatteryStatsItem>()
            var cursorSampleId: Long? = null
            while (true) {
                var foundTarget: List<BatteryStatsItem>? = null
                val pageCount = database.query(
                    tableName,
                    columns,
                    cursorSampleId?.let { "sampleId < ?" },
                    cursorSampleId?.let { arrayOf(it.toString()) },
                    null,
                    null,
                    "sampleId DESC",
                    BACKWARD_PAGE_SIZE.toString()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val item = cursor.toRecord()
                        cursorSampleId = item.sampleId
                        val newer = currentRunDesc.lastOrNull()
                        val isCharging = item.isChargingSample()
                        if (newer != null && (!isCharging || !item.isInContinuousRunWith(newer))) {
                            val run = currentRunDesc.asReversed().toList()
                            currentRunDesc.clear()
                            if (fallback.isEmpty()) fallback = run
                            if (run.last().batteryPercentage - run.first().batteryPercentage >= MIN_CHARGING_SESSION_PERCENTAGE) {
                                foundTarget = run
                                break
                            }
                        }
                        if (isCharging) currentRunDesc.add(item)
                    }
                    cursor.count
                }
                foundTarget?.let { return it }
                if (pageCount < BACKWARD_PAGE_SIZE) break
            }
            if (currentRunDesc.isNotEmpty()) {
                val run = currentRunDesc.asReversed().toList()
                if (fallback.isEmpty()) fallback = run
                if (run.last().batteryPercentage - run.first().batteryPercentage >= MIN_CHARGING_SESSION_PERCENTAGE) {
                    return run
                }
            }
            fallback
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    internal fun syncDerivedIndex(database: SQLiteDatabase = writableDatabase) {
        synchronized(indexSyncLock) {
            createDerivedIndexTables(database)
            database.transaction {
            if (!tableExists(database, tableName)) return@transaction
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS BatteryDataCaptureElapsed ON $tableName(captureId, elapsedRealtimeMs, sampleId)"
            )
            database.execSQL(
                "CREATE INDEX IF NOT EXISTS BatteryDataBootElapsed ON $tableName(bootCount, elapsedRealtimeMs, sampleId)"
            )
            val meta = readIndexMeta(database)
            val fullRebuild = meta == null || meta.schemaVersion != INDEX_SCHEMA_VERSION
            if (!fullRebuild) {
                val latestSampleId = rawQuery("SELECT COALESCE(MAX(sampleId), 0) FROM $tableName", null).use {
                    it.moveToFirst()
                    it.getLong(0)
                }
                if (latestSampleId == meta.lastProcessedSampleId) return@transaction
            }
            if (fullRebuild) {
                delete(sessionIndexTableName, null, null)
                delete(healthIndexTableName, null, null)
                delete(indexMetaTableName, null, null)
            }
            val lastProcessed = if (fullRebuild) 0L else meta.lastProcessedSampleId
            val openSessionStart = if (fullRebuild) null else meta.openSessionStartSampleId
            val openHealthStart = if (fullRebuild) null else meta.openHealthStartSampleId
            var hasLegacyRows = if (fullRebuild) false else meta.hasLegacyRows
            val resumeFrom = if (fullRebuild) {
                0L
            } else {
                listOfNotNull(openSessionStart, openHealthStart, lastProcessed + 1).min()
            }
            val sessionThreshold = openSessionStart ?: (lastProcessed + 1)
            val healthThreshold = openHealthStart ?: (lastProcessed + 1)

            val sessionScanner = StreamingSessionScanner(
                collectSamples = false,
                initialOpenBoundary = if (!fullRebuild && openSessionStart != null) {
                    meta.openSessionStartBoundary ?: SessionBoundary.GAP
                } else null
            )
            val healthScanner = StreamingHealthScanner()
            val sessionStmt = database.compileStatement(
                """
                INSERT OR REPLACE INTO $sessionIndexTableName (
                    sessionKind, firstTimestamp, lastTimestamp, sampleCount, digest,
                    previousDigest, followingDigest, startBoundary, endBoundary,
                    firstPercentage, lastPercentage, chargeSource, duration, usesUtcTime,
                    minTimestamp, captureId, firstSampleId, endpointSampleId,
                    firstChartTime, endpointChartTime, chartPadding
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            val healthStmt = database.compileStatement(
                """
                INSERT OR REPLACE INTO $healthIndexTableName (
                    startSampleId, endSampleId, startTimestamp, endTimestamp,
                    usesUtcTime, chargedPercentage, chargedCapacity
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )

            try {
                var sawLegacy = false
                var sawModern = false
                var lastLegacyTs = Long.MIN_VALUE
                var lastModernCaptureId = Long.MIN_VALUE
                var lastModernElapsed = Long.MIN_VALUE
                val closedModernCaptures = HashSet<Long>()
                if (!fullRebuild && resumeFrom > 0L) {
                    database.query(
                        tableName, columns, "sampleId < ?", arrayOf(resumeFrom.toString()),
                        null, null, "sampleId DESC", "1"
                    ).use { cursor ->
                        if (cursor.moveToFirst()) {
                            val prev = cursor.toRecord()
                            if (prev.elapsedRealtimeMs != null) {
                                sawModern = true
                                lastModernCaptureId = prev.captureId
                                lastModernElapsed = prev.elapsedRealtimeMs
                            } else {
                                lastLegacyTs = prev.timestamp
                            }
                        }
                    }
                }

                var nextSampleId = resumeFrom
                var maxSeenSampleId = lastProcessed
                var anomaly = false
                while (true) {
                    var count = 0
                    database.query(
                        tableName,
                        columns,
                        "sampleId >= ?",
                        arrayOf(nextSampleId.toString()),
                        null,
                        null,
                        "sampleId ASC",
                        INDEX_SCAN_CHUNK_SIZE.toString()
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            count++
                            val item = cursor.toRecord()
                            nextSampleId = item.sampleId + 1
                            if (item.sampleId > maxSeenSampleId) maxSeenSampleId = item.sampleId

                            val elapsed = item.elapsedRealtimeMs
                            if (elapsed == null) {
                                if (sawModern || (!fullRebuild && !hasLegacyRows) || item.timestamp < lastLegacyTs) {
                                    anomaly = true
                                    break
                                }
                                sawLegacy = true
                                hasLegacyRows = true
                                lastLegacyTs = item.timestamp
                            } else {
                                sawModern = true
                                if (item.captureId != lastModernCaptureId) {
                                    if (lastModernCaptureId != Long.MIN_VALUE) {
                                        closedModernCaptures.add(lastModernCaptureId)
                                    }
                                    if (item.captureId in closedModernCaptures) {
                                        anomaly = true
                                        break
                                    }
                                    lastModernCaptureId = item.captureId
                                    lastModernElapsed = elapsed
                                } else {
                                    if (elapsed < lastModernElapsed) {
                                        anomaly = true
                                        break
                                    }
                                    lastModernElapsed = elapsed
                                }
                            }

                            if (item.sampleId >= sessionThreshold) {
                                sessionScanner.accept(item.toHistorySample())?.let { emitted ->
                                    bindSessionInsert(sessionStmt, emitted.indexed)
                                    sessionStmt.executeInsert()
                                }
                            }
                            if (item.sampleId >= healthThreshold) {
                                healthScanner.accept(item)?.let { segment ->
                                    bindHealthInsert(healthStmt, segment)
                                    healthStmt.executeInsert()
                                }
                            }
                        }
                    }
                    if (anomaly || count < INDEX_SCAN_CHUNK_SIZE) break
                }

                if (anomaly) {
                    syncDerivedIndexOrdered(database, sessionStmt, healthStmt)
                } else {
                    writeIndexMeta(
                        database = database,
                        lastProcessedSampleId = maxSeenSampleId,
                        openSessionStartSampleId = sessionScanner.openSessionStartSampleId,
                        openSessionStartBoundary = sessionScanner.openSessionStartBoundary,
                        openHealthStartSampleId = healthScanner.openRunStartSampleId,
                        hasLegacyRows = hasLegacyRows
                    )
                }
            } finally {
                sessionStmt.close()
                healthStmt.close()
            }
            }
        }
    }

    private fun syncDerivedIndexOrdered(
        database: SQLiteDatabase,
        sessionStmt: android.database.sqlite.SQLiteStatement,
        healthStmt: android.database.sqlite.SQLiteStatement
    ) {
        delete(database, sessionIndexTableName)
        delete(database, healthIndexTableName)
        val sessionScanner = StreamingSessionScanner(collectSamples = false)
        val healthScanner = StreamingHealthScanner()
        var maxSampleId = 0L
        var hasLegacyRows = false

        var lastLegacyTs = Long.MIN_VALUE
        var lastLegacyId = Long.MIN_VALUE
        while (true) {
            var count = 0
            val selection = if (lastLegacyId == Long.MIN_VALUE) {
                "elapsedRealtimeMs IS NULL"
            } else {
                "elapsedRealtimeMs IS NULL AND (timestamp > ? OR (timestamp = ? AND sampleId > ?))"
            }
            val args = if (lastLegacyId == Long.MIN_VALUE) null else arrayOf(
                lastLegacyTs.toString(),
                lastLegacyTs.toString(),
                lastLegacyId.toString()
            )
            database.query(
                tableName,
                columns,
                selection,
                args,
                null,
                null,
                "timestamp ASC, sampleId ASC",
                INDEX_SCAN_CHUNK_SIZE.toString()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    count++
                    hasLegacyRows = true
                    val item = cursor.toRecord()
                    lastLegacyTs = item.timestamp
                    lastLegacyId = item.sampleId
                    if (item.sampleId > maxSampleId) maxSampleId = item.sampleId
                    sessionScanner.accept(item.toHistorySample())?.let { emitted ->
                        bindSessionInsert(sessionStmt, emitted.indexed)
                        sessionStmt.executeInsert()
                    }
                    healthScanner.accept(item)?.let { segment ->
                        bindHealthInsert(healthStmt, segment)
                        healthStmt.executeInsert()
                    }
                }
            }
            if (count < INDEX_SCAN_CHUNK_SIZE) break
        }

        val captureIds = mutableListOf<Long>()
        database.rawQuery(
            "SELECT captureId FROM $tableName WHERE elapsedRealtimeMs IS NOT NULL GROUP BY captureId ORDER BY MIN(sampleId) ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) captureIds.add(cursor.getLong(0))
        }
        for (captureId in captureIds) {
            var lastElapsed: Long? = null
            var lastSampleId = 0L
            while (true) {
                var count = 0
                val elapsed = lastElapsed
                val selection = "captureId = ? AND elapsedRealtimeMs IS NOT NULL" +
                    if (elapsed == null) "" else " AND elapsedRealtimeMs >= ? AND (elapsedRealtimeMs > ? OR sampleId > ?)"
                val args = if (elapsed == null) arrayOf(captureId.toString())
                    else arrayOf(captureId.toString(), elapsed.toString(), elapsed.toString(), lastSampleId.toString())
                database.query(
                    tableName,
                    columns,
                    selection,
                    args,
                    null,
                    null,
                    "elapsedRealtimeMs ASC, sampleId ASC",
                    INDEX_SCAN_CHUNK_SIZE.toString()
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        count++
                        val item = cursor.toRecord()
                        lastElapsed = item.elapsedRealtimeMs
                        lastSampleId = item.sampleId
                        if (item.sampleId > maxSampleId) maxSampleId = item.sampleId
                        sessionScanner.accept(item.toHistorySample())?.let { emitted ->
                            bindSessionInsert(sessionStmt, emitted.indexed)
                            sessionStmt.executeInsert()
                        }
                        healthScanner.accept(item)?.let { segment ->
                            bindHealthInsert(healthStmt, segment)
                            healthStmt.executeInsert()
                        }
                    }
                }
                if (count < INDEX_SCAN_CHUNK_SIZE) break
            }
        }

        writeIndexMeta(
            database = database,
            lastProcessedSampleId = maxSampleId,
            openSessionStartSampleId = sessionScanner.openSessionStartSampleId,
            openSessionStartBoundary = sessionScanner.openSessionStartBoundary,
            openHealthStartSampleId = healthScanner.openRunStartSampleId,
            hasLegacyRows = hasLegacyRows
        )
    }

    private fun delete(database: SQLiteDatabase, table: String) {
        database.delete(table, null, null)
    }

    private fun bindSessionInsert(
        stmt: android.database.sqlite.SQLiteStatement,
        indexed: IndexedHistorySession
    ) {
        val summary = indexed.summary
        val ref = summary.ref
        stmt.clearBindings()
        stmt.bindString(1, ref.kind.name)
        stmt.bindLong(2, ref.firstTimestamp)
        stmt.bindLong(3, ref.lastTimestamp)
        stmt.bindLong(4, ref.sampleCount.toLong())
        stmt.bindString(5, ref.digest)
        if (ref.previousDigest != null) stmt.bindString(6, ref.previousDigest) else stmt.bindNull(6)
        if (ref.followingDigest != null) stmt.bindString(7, ref.followingDigest) else stmt.bindNull(7)
        stmt.bindString(8, ref.start.name)
        stmt.bindString(9, ref.end.name)
        stmt.bindLong(10, summary.firstPercentage.toLong())
        stmt.bindLong(11, summary.lastPercentage.toLong())
        stmt.bindString(12, summary.chargeSource.name)
        stmt.bindLong(13, summary.duration)
        stmt.bindLong(14, if (summary.usesUtcTime) 1L else 0L)
        stmt.bindLong(15, indexed.minTimestamp)
        stmt.bindLong(16, indexed.captureId)
        stmt.bindLong(17, indexed.firstSampleId)
        stmt.bindLong(18, indexed.endpointSampleId)
        stmt.bindLong(19, indexed.firstChartTime)
        stmt.bindLong(20, indexed.endpointChartTime)
        stmt.bindLong(21, indexed.chartPadding)
    }

    private fun bindHealthInsert(
        stmt: android.database.sqlite.SQLiteStatement,
        segment: IndexedHealthSegment
    ) {
        stmt.clearBindings()
        stmt.bindLong(1, segment.startSampleId)
        stmt.bindLong(2, segment.endSampleId)
        stmt.bindLong(3, segment.startTimestamp)
        stmt.bindLong(4, segment.endTimestamp)
        stmt.bindLong(5, if (segment.usesUtcTime) 1L else 0L)
        stmt.bindLong(6, segment.chargedPercentage.toLong())
        stmt.bindLong(7, segment.chargedCapacity.toLong())
    }

    private fun readIndexMeta(database: SQLiteDatabase): IndexMeta? =
        database.query(
            indexMetaTableName,
            arrayOf(
                "schemaVersion",
                "lastProcessedSampleId",
                "openSessionStartSampleId",
                "openSessionStartBoundary",
                "openHealthStartSampleId",
                "hasLegacyRows"
            ),
            "id = 1",
            null,
            null,
            null,
            null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val rawBoundary = if (cursor.isNull(3)) null else cursor.getString(3)
            IndexMeta(
                schemaVersion = cursor.getInt(0),
                lastProcessedSampleId = cursor.getLong(1),
                openSessionStartSampleId = if (cursor.isNull(2)) null else cursor.getLong(2),
                openSessionStartBoundary = rawBoundary?.let { name ->
                    SessionBoundary.entries.firstOrNull { it.name == name }
                },
                openHealthStartSampleId = if (cursor.isNull(4)) null else cursor.getLong(4),
                hasLegacyRows = cursor.getInt(5) != 0
            )
        }

    private fun writeIndexMeta(
        database: SQLiteDatabase,
        lastProcessedSampleId: Long,
        openSessionStartSampleId: Long?,
        openSessionStartBoundary: SessionBoundary?,
        openHealthStartSampleId: Long?,
        hasLegacyRows: Boolean
    ) {
        val values = ContentValues().apply {
            put("id", 1)
            put("schemaVersion", INDEX_SCHEMA_VERSION)
            put("lastProcessedSampleId", lastProcessedSampleId)
            if (openSessionStartSampleId != null) put("openSessionStartSampleId", openSessionStartSampleId)
            else putNull("openSessionStartSampleId")
            if (openSessionStartBoundary != null) put("openSessionStartBoundary", openSessionStartBoundary.name)
            else putNull("openSessionStartBoundary")
            if (openHealthStartSampleId != null) put("openHealthStartSampleId", openHealthStartSampleId)
            else putNull("openHealthStartSampleId")
            put("hasLegacyRows", if (hasLegacyRows) 1 else 0)
        }
        database.insertWithOnConflict(indexMetaTableName, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    internal fun readBatteryHealth(
        now: Long,
        maxSampleId: Long? = null,
        legacyOnly: Boolean = false,
        maxLegacyTimestamp: Long? = null
    ): BatteryHealthReport = try {
        val database = writableDatabase
        syncDerivedIndex(database)
        database.transaction(exclusive = false) {
            if (!tableExists(database, tableName)) return@transaction BatteryHealthReport()
            val meta = readIndexMeta(database)
            val cutoff = now - HISTORY_WINDOW_SECONDS
            val legacyCutoff = legacyClock(now) - HISTORY_WINDOW_SECONDS
            val minCutoff = minOf(cutoff, legacyCutoff)
            val effectiveMaxSampleId = maxSampleId ?: Long.MAX_VALUE

            val segments = mutableListOf<IndexedHealthSegment>()
            val reEvalRanges = mutableListOf<LongRange>()
            database.query(
                healthIndexTableName,
                arrayOf(
                    "startSampleId",
                    "endSampleId",
                    "startTimestamp",
                    "endTimestamp",
                    "usesUtcTime",
                    "chargedPercentage",
                    "chargedCapacity"
                ),
                "endTimestamp >= ? AND startSampleId <= ?",
                arrayOf(minCutoff.toString(), effectiveMaxSampleId.toString()),
                null,
                null,
                "startSampleId ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val usesUtcTime = cursor.getInt(4) != 0
                    if (legacyOnly && usesUtcTime) continue
                    val startSampleId = cursor.getLong(0)
                    val endSampleId = cursor.getLong(1)
                    val startTimestamp = cursor.getLong(2)
                    val endTimestamp = cursor.getLong(3)
                    val rowCutoff = if (usesUtcTime) cutoff else legacyCutoff
                    if (endTimestamp < rowCutoff) continue
                    if (!usesUtcTime && maxLegacyTimestamp != null && startTimestamp > maxLegacyTimestamp) continue

                    val straddlesStart = startTimestamp < rowCutoff
                    val straddlesEnd = endSampleId > effectiveMaxSampleId ||
                        (!usesUtcTime && maxLegacyTimestamp != null && endTimestamp > maxLegacyTimestamp)
                    if (!straddlesStart && !straddlesEnd) {
                        segments.add(
                            IndexedHealthSegment(
                                startSampleId = startSampleId,
                                endSampleId = endSampleId,
                                startTimestamp = startTimestamp,
                                endTimestamp = endTimestamp,
                                usesUtcTime = usesUtcTime,
                                chargedPercentage = cursor.getInt(5),
                                chargedCapacity = cursor.getInt(6)
                            )
                        )
                    } else {
                        reEvalRanges.add(startSampleId..minOf(endSampleId, effectiveMaxSampleId))
                    }
                }
            }

            val openStart = meta?.openHealthStartSampleId
            if (openStart != null && openStart <= effectiveMaxSampleId) {
                reEvalRanges.add(openStart..effectiveMaxSampleId)
            }

            for (range in reEvalRanges) {
                evaluateHealthRange(
                    database = database,
                    startSampleId = range.first,
                    endSampleId = range.last,
                    cutoff = cutoff,
                    legacyCutoff = legacyCutoff,
                    legacyOnly = legacyOnly,
                    maxLegacyTimestamp = maxLegacyTimestamp,
                    out = segments
                )
            }
            aggregateHealthSegments(segments)
        }
    } catch (e: Exception) {
        e.printStackTrace()
        BatteryHealthReport()
    }

    private fun evaluateHealthRange(
        database: SQLiteDatabase,
        startSampleId: Long,
        endSampleId: Long,
        cutoff: Long,
        legacyCutoff: Long,
        legacyOnly: Boolean,
        maxLegacyTimestamp: Long?,
        out: MutableList<IndexedHealthSegment>
    ) {
        val scanner = StreamingHealthScanner()
        var nextId = startSampleId
        while (nextId <= endSampleId) {
            var count = 0
            database.query(
                tableName,
                columns,
                "sampleId BETWEEN ? AND ?",
                arrayOf(nextId.toString(), endSampleId.toString()),
                null,
                null,
                "sampleId ASC",
                INDEX_SCAN_CHUNK_SIZE.toString()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    count++
                    val item = cursor.toRecord()
                    nextId = item.sampleId + 1
                    if (legacyOnly && item.elapsedRealtimeMs != null) continue
                    val rowCutoff = if (item.elapsedRealtimeMs != null) cutoff else legacyCutoff
                    if (item.timestamp < rowCutoff) continue
                    if (item.elapsedRealtimeMs == null && maxLegacyTimestamp != null && item.timestamp > maxLegacyTimestamp) continue
                    scanner.accept(item)?.let(out::add)
                }
            }
            if (count < INDEX_SCAN_CHUNK_SIZE) break
        }
        scanner.finish()?.let(out::add)
    }

    internal fun readHistoryIndexedSnapshot(now: Long): HistorySnapshot {
        val database = writableDatabase
        syncDerivedIndex(database)
        return database.transaction(exclusive = false) {
            if (!tableExists(database, tableName)) {
                return@transaction HistorySnapshot.fromIndex(emptyList(), now, legacyClock(now))
            }
            val cutoff = now - HISTORY_WINDOW_SECONDS
            val legacyNow = legacyClock(now)
            val legacyCutoff = legacyNow - HISTORY_WINDOW_SECONDS
            val deletedSessions = readDeletedSessions(database, minOf(cutoff, legacyCutoff))
            val indexedSessions = mutableListOf<IndexedHistorySession>()
            database.query(
                sessionIndexTableName,
                arrayOf(
                    "sessionKind",
                    "firstTimestamp",
                    "lastTimestamp",
                    "sampleCount",
                    "digest",
                    "previousDigest",
                    "followingDigest",
                    "startBoundary",
                    "endBoundary",
                    "firstPercentage",
                    "lastPercentage",
                    "chargeSource",
                    "duration",
                    "usesUtcTime",
                    "minTimestamp",
                    "captureId",
                    "firstSampleId",
                    "endpointSampleId",
                    "firstChartTime",
                    "endpointChartTime",
                    "chartPadding"
                ),
                "(usesUtcTime = 1 AND minTimestamp >= ?) OR (usesUtcTime = 0 AND minTimestamp >= ? AND lastTimestamp <= ?)",
                arrayOf(cutoff.toString(), legacyCutoff.toString(), legacyNow.toString()),
                null,
                null,
                "usesUtcTime ASC, firstSampleId ASC, rowid ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val kind = SessionKind.entries.firstOrNull { it.name == cursor.getString(0) } ?: continue
                    val startBoundary = SessionBoundary.entries.firstOrNull { it.name == cursor.getString(7) } ?: continue
                    val endBoundary = SessionBoundary.entries.firstOrNull { it.name == cursor.getString(8) } ?: continue
                    val chargeSource = ChargeSource.entries.firstOrNull { it.name == cursor.getString(11) }
                        ?: ChargeSource.UNKNOWN
                    val ref = SessionRef(
                        kind = kind,
                        firstTimestamp = cursor.getLong(1),
                        lastTimestamp = cursor.getLong(2),
                        sampleCount = cursor.getInt(3),
                        digest = cursor.getString(4),
                        previousDigest = if (cursor.isNull(5)) null else cursor.getString(5),
                        followingDigest = if (cursor.isNull(6)) null else cursor.getString(6),
                        start = startBoundary,
                        end = endBoundary
                    )
                    val firstSampleId = cursor.getLong(16)
                    val endpointSampleId = cursor.getLong(17)
                    val summary = HistorySessionSummary(
                        ref = ref,
                        firstPercentage = cursor.getInt(9),
                        lastPercentage = cursor.getInt(10),
                        chargeSource = chargeSource,
                        duration = cursor.getLong(12),
                        usesUtcTime = cursor.getInt(13) != 0,
                        deletionKey = ref.toBoundaryDeletionKey(firstSampleId, endpointSampleId)
                    )
                    if (summary.isDeleted(deletedSessions)) continue
                    indexedSessions.add(
                        IndexedHistorySession(
                            summary = summary,
                            minTimestamp = cursor.getLong(14),
                            captureId = cursor.getLong(15),
                            firstSampleId = firstSampleId,
                            endpointSampleId = endpointSampleId,
                            firstChartTime = cursor.getLong(18),
                            endpointChartTime = cursor.getLong(19),
                            chartPadding = cursor.getLong(20)
                        )
                    )
                }
            }
            val lastSampleId = readIndexMeta(database)?.lastProcessedSampleId ?: 0L
            val latestRow = readLatest(database)
            HistorySnapshot.fromIndex(
                indexedSessions = indexedSessions,
                now = now,
                legacyNow = legacyNow,
                lastSampleId = lastSampleId,
                lastCaptureId = latestRow?.captureId,
                lastPowerConnected = latestRow?.powerConnected?.takeIf { it in 0..1 },
                loadSession = { indexed -> loadSessionForIndex(indexed, lastSampleId) },
                loadSlice = { indexed, windowStart, windowEnd ->
                    readSessionSlice(indexed, windowStart, windowEnd, lastSampleId)
                },
                loadHealth = { indexed, queryNow ->
                    if (indexed.summary.usesUtcTime) {
                        readBatteryHealth(queryNow, maxSampleId = indexed.endpointSampleId)
                    } else {
                        readBatteryHealth(
                            queryNow,
                            maxSampleId = indexed.endpointSampleId,
                            legacyOnly = true,
                            maxLegacyTimestamp = indexed.summary.ref.lastTimestamp
                        )
                    }
                }
            )
        }
    }

    private fun loadSessionForIndex(indexed: IndexedHistorySession, maxSampleId: Long): Session? {
        val database = readableDatabase
        val usesUtcTime = indexed.summary.usesUtcTime
        val scanner = StreamingSessionScanner(
            collectSamples = true,
            initialOpenBoundary = indexed.summary.ref.start
        )
        if (!usesUtcTime) {
            database.query(
                tableName,
                columns,
                "elapsedRealtimeMs IS NULL AND timestamp BETWEEN ? AND ? AND sampleId <= ?",
                arrayOf(indexed.minTimestamp.toString(), indexed.summary.ref.lastTimestamp.toString(), maxSampleId.toString()),
                null,
                null,
                "timestamp ASC, sampleId ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val sample = cursor.toRecord().toHistorySample()
                    val emitted = scanner.accept(sample) ?: continue
                    if (emitted.indexed.summary.ref == indexed.summary.ref) return emitted.session
                }
            }
        } else {
            val firstCaptureId = database.rawQuery(
                "SELECT captureId FROM $tableName WHERE sampleId = ?",
                arrayOf(indexed.firstSampleId.toString())
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else indexed.captureId }
            val lastCaptureId = indexed.captureId
            val captureIds = if (firstCaptureId == lastCaptureId) {
                listOf(lastCaptureId)
            } else {
                buildList {
                    database.rawQuery(
                        """
                        SELECT captureId FROM $tableName
                        WHERE elapsedRealtimeMs IS NOT NULL AND sampleId <= ?
                        GROUP BY captureId
                        HAVING MIN(sampleId) BETWEEN
                            COALESCE((SELECT MIN(sampleId) FROM $tableName WHERE captureId = ? AND elapsedRealtimeMs IS NOT NULL AND sampleId <= ?), 0)
                            AND COALESCE((SELECT MIN(sampleId) FROM $tableName WHERE captureId = ? AND elapsedRealtimeMs IS NOT NULL AND sampleId <= ?), ?)
                        ORDER BY MIN(sampleId) ASC
                        """.trimIndent(),
                        arrayOf(
                            maxSampleId.toString(),
                            firstCaptureId.toString(), maxSampleId.toString(),
                            lastCaptureId.toString(), maxSampleId.toString(), maxSampleId.toString()
                        )
                    ).use { cursor ->
                        while (cursor.moveToNext()) add(cursor.getLong(0))
                    }
                }
            }
            if (captureIds.size <= 1) {
                val targetCapture = captureIds.firstOrNull() ?: lastCaptureId
                queryModernCapture(database, targetCapture, indexed.firstChartTime, indexed.endpointChartTime, maxSampleId).use { cursor ->
                    while (cursor.moveToNext()) {
                        val sample = cursor.toRecord().toHistorySample()
                        if (sample.chartTime == indexed.firstChartTime && sample.sampleId < indexed.firstSampleId ||
                            sample.chartTime == indexed.endpointChartTime && sample.sampleId > indexed.endpointSampleId
                        ) continue
                        val emitted = scanner.accept(sample) ?: continue
                        if (emitted.indexed.summary.ref == indexed.summary.ref) return emitted.session
                    }
                }
            } else {
                val firstCapture = captureIds.first()
                val lastCapture = captureIds.last()
                for (captureId in captureIds) {
                    val cursor = when (captureId) {
                        firstCapture -> database.query(
                            tableName,
                            columns,
                            "captureId = ? AND elapsedRealtimeMs >= ? AND sampleId <= ?",
                            arrayOf(captureId.toString(), indexed.firstChartTime.toString(), maxSampleId.toString()),
                            null,
                            null,
                            "elapsedRealtimeMs ASC, sampleId ASC"
                        )
                        lastCapture -> queryModernCapture(
                            database,
                            captureId,
                            Long.MIN_VALUE,
                            indexed.endpointChartTime,
                            maxSampleId
                        )
                        else -> database.query(
                            tableName,
                            columns,
                            "captureId = ? AND elapsedRealtimeMs IS NOT NULL AND sampleId <= ?",
                            arrayOf(captureId.toString(), maxSampleId.toString()),
                            null,
                            null,
                            "elapsedRealtimeMs ASC, sampleId ASC"
                        )
                    }
                    cursor.use { c ->
                        while (c.moveToNext()) {
                            val sample = c.toRecord().toHistorySample()
                            if (captureId == firstCapture &&
                                sample.chartTime == indexed.firstChartTime && sample.sampleId < indexed.firstSampleId
                            ) continue
                            if (captureId == lastCapture &&
                                sample.chartTime == indexed.endpointChartTime && sample.sampleId > indexed.endpointSampleId
                            ) continue
                            val emitted = scanner.accept(sample) ?: continue
                            if (emitted.indexed.summary.ref == indexed.summary.ref) return emitted.session
                        }
                    }
                }
            }
        }
        val finalized = scanner.finishBoundary(indexed.summary.ref.end)
        if (finalized?.indexed?.summary?.ref == indexed.summary.ref) return finalized.session
        return null
    }

    private fun queryModernCapture(
        database: SQLiteDatabase,
        captureId: Long,
        start: Long,
        end: Long,
        maxSampleId: Long
    ): Cursor = database.query(
        tableName,
        columns,
        "captureId = ? AND elapsedRealtimeMs BETWEEN ? AND ? AND sampleId <= ?",
        arrayOf(captureId.toString(), start.toString(), end.toString(), maxSampleId.toString()),
        null,
        null,
        "elapsedRealtimeMs ASC, sampleId ASC"
    )

    internal fun readSessionSlice(
        indexed: IndexedHistorySession,
        windowStart: Long,
        windowEnd: Long,
        maxSampleId: Long = Long.MAX_VALUE
    ): List<HistorySample> {
        val database = readableDatabase
        if (!indexed.summary.usesUtcTime) {
            if (windowStart > windowEnd) return emptyList()
            return database.query(
                tableName,
                columns,
                "timestamp BETWEEN ? AND ? AND elapsedRealtimeMs IS NULL AND sampleId <= ?",
                arrayOf(windowStart.toString(), windowEnd.toString(), maxSampleId.toString()),
                null,
                null,
                "timestamp ASC, sampleId ASC"
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toRecord().toHistorySample()) }
            }
        }

        val distinctBoots = buildList {
            database.rawQuery(
                "SELECT DISTINCT bootCount FROM $tableName WHERE sampleId IN (?, ?) AND bootCount IS NOT NULL",
                arrayOf(indexed.firstSampleId.toString(), indexed.endpointSampleId.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) add(cursor.getInt(0))
            }
        }
        val padding = indexed.chartPadding + 60L
        val fromTs = indexed.minTimestamp - padding
        val toTs = indexed.summary.ref.lastTimestamp + padding
        val hasNullBootInWindow = distinctBoots.size == 1 && database.rawQuery(
            "SELECT 1 FROM $tableName WHERE elapsedRealtimeMs IS NOT NULL AND bootCount IS NULL AND timestamp BETWEEN ? AND ? AND sampleId <= ? LIMIT 1",
            arrayOf(fromTs.toString(), toTs.toString(), maxSampleId.toString())
        ).use { it.moveToFirst() }

        if (windowStart > windowEnd || distinctBoots.size > 1 || hasNullBootInWindow) {
            return database.query(
                tableName,
                columns,
                "elapsedRealtimeMs IS NOT NULL AND timestamp BETWEEN ? AND ? AND sampleId <= ?",
                arrayOf(fromTs.toString(), toTs.toString(), maxSampleId.toString()),
                null,
                null,
                "sampleId ASC"
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toRecord().toHistorySample()) }
            }
        }

        val endpointBoot = distinctBoots.singleOrNull()

        if (endpointBoot != null) {
            return database.query(
                tableName,
                columns,
                "bootCount = ? AND elapsedRealtimeMs BETWEEN ? AND ? AND sampleId <= ?",
                arrayOf(endpointBoot.toString(), windowStart.toString(), windowEnd.toString(), maxSampleId.toString()),
                null,
                null,
                "elapsedRealtimeMs ASC, sampleId ASC"
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toRecord().toHistorySample()) }
            }
        }

        return queryModernCapture(database, indexed.captureId, windowStart, windowEnd, maxSampleId).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.toRecord().toHistorySample()) }
        }
    }

    private fun readDeletedSessions(database: SQLiteDatabase, minLastTimestamp: Long): Set<DeletedSessionKey> {
        val deletedSessions = mutableSetOf<DeletedSessionKey>()
        if (!tableExists(database, deletedTableName)) return deletedSessions
        database.query(
            deletedTableName,
            deletedColumns,
            "lastTimestamp >= ?",
            arrayOf(minLastTimestamp.toString()),
            null,
            null,
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val kind = SessionKind.entries.firstOrNull { it.name == cursor.getString(0) } ?: continue
                deletedSessions.add(
                    DeletedSessionKey(
                        kind = kind,
                        firstTimestamp = cursor.getLong(1),
                        lastTimestamp = cursor.getLong(2),
                        digest = cursor.getString(3)
                    )
                )
            }
        }
        return deletedSessions
    }

    internal fun readHistorySnapshotInput(now: Long): HistoryDatabaseSnapshot {
        val database = readableDatabase
        return database.transaction(exclusive = false) {
            if (!tableExists(database, tableName)) {
                return@transaction HistoryDatabaseSnapshot(emptyList(), emptySet())
            }
            val cutoff = now - HISTORY_WINDOW_SECONDS
            val legacyCutoff = legacyClock(now) - HISTORY_WINDOW_SECONDS
            val records = readRecentRecords(database, now, HISTORY_WINDOW_SECONDS)
            val deletedSessions = readDeletedSessions(database, minOf(cutoff, legacyCutoff))
            HistoryDatabaseSnapshot(records, deletedSessions)
        }
    }

    fun deleteAll() {
        val dataBase = writableDatabase
        synchronized(indexSyncLock) {
            dataBase.transaction {
                if (tableExists(dataBase, tableName)) delete(tableName, null, null)
                if (tableExists(dataBase, deletedTableName)) delete(deletedTableName, null, null)
                if (tableExists(dataBase, sessionIndexTableName)) delete(sessionIndexTableName, null, null)
                if (tableExists(dataBase, healthIndexTableName)) delete(healthIndexTableName, null, null)
                if (tableExists(dataBase, indexMetaTableName)) delete(indexMetaTableName, null, null)
            }
        }
    }

    private fun tableExists(dataBase: SQLiteDatabase, name: String): Boolean =
        dataBase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(name)
        ).use { it.moveToFirst() }
}

internal data class HistoryDatabaseSnapshot(
    val records: List<BatteryStatsItem>,
    val deletedSessions: Set<DeletedSessionKey>
)

private fun Cursor.toRecord() = BatteryStatsItem(
    getLong(0), getString(1), getInt(2), getInt(3), getInt(4), getInt(5),
    getInt(6), getInt(7), getInt(8), getLong(9), getInt(10), getLong(11),
    if (isNull(12)) null else getLong(12),
    if (isNull(13)) null else getInt(13)
)

private fun BatteryStatsItem.toHistorySample(): HistorySample = HistorySample.from(this)
