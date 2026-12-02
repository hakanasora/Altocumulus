package altocumulus.battery.stats.bridge

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import altocumulus.battery.stats.BackgroundService
import altocumulus.battery.stats.FloatMonitorService
import altocumulus.battery.stats.R
import altocumulus.battery.stats.objects.BatteryStatsProvider
import altocumulus.battery.stats.objects.BatteryStatsRecorder
import altocumulus.battery.stats.utils.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TimeZone
import kotlin.math.abs

private const val MAX_CHART_SIMPLIFIED_POINTS = 500
private const val HOME_CHART_WINDOW_SECONDS = 24L * 3600L

internal class AltocumulusBridgePlugin(
    private val context: Context,
    private val activityProvider: () -> Activity?
) : AltocumulusHostApi {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconCache = PackageIconCache(appContext)
    private var flutterApi: AltocumulusFlutterApi? = null
    private var historyCollectorJob: Job? = null

    fun attachFlutterApi(api: AltocumulusFlutterApi) {
        flutterApi = api
        historyCollectorJob?.cancel()
        val store = BatteryHistoryLoader.get(appContext)
        store.warm()
        historyCollectorJob = scope.launch {
            store.states.collect {
                withContext(Dispatchers.Main) {
                    runCatching { flutterApi?.onHistoryStoreUpdated() }
                }
            }
        }
    }

    fun dispose() {
        historyCollectorJob?.cancel()
        flutterApi = null
        scope.cancel()
    }

    override fun getLiveBatterySnapshot(callback: (Result<LiveBatterySnapshotDto>) -> Unit) {
        launchCallback(callback) {
            readLiveSnapshot()
        }
    }

    override fun getHomeSummary(
        includeUsageReport: Boolean,
        includeChargingSummary: Boolean,
        include24hChartOnly: Boolean,
        callback: (Result<HomeSummaryDto>) -> Unit
    ) {
        launchCallback(callback) {
            val snapshot = readLiveSnapshot()
            var usedPercentage = 0
            var screenOnDuration = 0L
            var remainingUsageTime = 0L
            var chartPoints: List<ChartPointDto> = emptyList()
            var activeCharging: ActiveChargingSummaryDto? = null

            val isChargingStatus = snapshot.batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING.toLong() ||
                snapshot.batteryStatus == BatteryManager.BATTERY_STATUS_FULL.toLong()
            if (include24hChartOnly || isChargingStatus) {
                val rows = BatteryStatsRecorder.getRecentRecords(HOME_CHART_WINDOW_SECONDS)
                val points = BatteryStatsRecordAnalysis(rows).calculateUsagePercentageDataPoints()
                chartPoints = toChartPoints(points)
                if (includeUsageReport) {
                    val report = BatteryStatsRecordAnalysis(
                        BatteryStatsRecorder.getLatestDischargingUsageRecords(HOME_CHART_WINDOW_SECONDS)
                    ).analyzeUsage()
                    usedPercentage = report.usedPercentage
                    screenOnDuration = report.screenOnDuration
                    remainingUsageTime = report.remainingUsageTime
                }
            } else if (includeUsageReport) {
                val report = BatteryStatsRecordAnalysis(
                    BatteryStatsRecorder.getLatestDischargingUsageRecords(HOME_CHART_WINDOW_SECONDS)
                ).analyzeUsage()
                usedPercentage = report.usedPercentage
                screenOnDuration = report.screenOnDuration
                remainingUsageTime = report.remainingUsageTime
                chartPoints = toChartPoints(report.percentageDataPoints)
            }

            if (includeChargingSummary) {
                val summary = BatteryStatsRecordAnalysis(
                    BatteryStatsRecorder.getActiveChargingRecords()
                ).analyzeActiveCharging()
                if (summary != null) {
                    activeCharging = ActiveChargingSummaryDto(
                        chargedPercentage = summary.chargedPercentage.toLong(),
                        duration = summary.duration,
                        averagePower = summary.averagePower.toLong()
                    )
                }
            }

            HomeSummaryDto(
                snapshot = snapshot,
                usedPercentage = usedPercentage.toLong(),
                screenOnDuration = screenOnDuration,
                remainingUsageTime = remainingUsageTime,
                percentageDataPoints = chartPoints,
                activeCharging = activeCharging
            )
        }
    }

    override fun getPowerConsumptionAnalysis(callback: (Result<PowerConsumptionAnalysisDto>) -> Unit) {
        launchCallback(callback) {
            val records = BatteryStatsRecorder.getLatestDischargingSessionRecords()
            val health = BatteryStatsRecorder.getBatteryHealth()
            val capacity = BatteryStatsProvider.getBatteryDesignCapacity(appContext)
            val report = BatteryStatsRecordAnalysis(records, precomputedHealth = health)
                .analyzePowerConsumption(capacity)
            toPowerConsumptionDto(report)
        }
    }

    override fun getChargingAnalysis(callback: (Result<ChargingAnalysisDto>) -> Unit) {
        launchCallback(callback) {
            val records = BatteryStatsRecorder.getLatestChargingSessionRecords()
            val health = BatteryStatsRecorder.getBatteryHealth()
            val report = BatteryStatsRecordAnalysis(records, precomputedHealth = health)
                .analyzeCharging()
            ChargingAnalysisDto(
                chargingStats = toReportDto(report.chargingStats),
                batteryHealth = toHealthDto(report.batteryHealth, asOf = null)
            )
        }
    }

    override fun getHistoryPage(
        offset: Long,
        limit: Long,
        forceRefresh: Boolean,
        callback: (Result<HistoryPageResultDto>) -> Unit
    ) {
        launchCallback(callback) {
            val store = BatteryHistoryLoader.get(appContext)
            var state = if (forceRefresh) store.warm() else store.current()
            if (state is HistorySnapshotStore.State.InitialLoading) {
                store.warm()
                state = withTimeoutOrNull(6_000L) {
                    store.states.first { it !is HistorySnapshotStore.State.InitialLoading }
                } ?: store.current()
            }
            val filterSpec = BatteryStatsProvider.getHistoryFilterSpec()
            val clock = GetTimeStamp()
            val wallClockEncoding = legacyWallClockEncoding()
            val zone = TimeZone.getDefault()

            when (state) {
                is HistorySnapshotStore.State.InitialLoading -> HistoryPageResultDto(
                    loadStatus = HistoryLoadStatusDto.INITIAL_LOADING,
                    refreshStatus = HistoryRefreshStatusDto.REFRESHING,
                    filterTier = toFilterTierDto(filterSpec.tier),
                    hideWirelessCharging = filterSpec.hideWirelessCharging,
                    isFilteringActive = filterSpec.isFilteringActive,
                    totalCount = 0,
                    hiddenCount = 0,
                    hasMore = false,
                    nextOffset = null,
                    items = emptyList()
                )
                is HistorySnapshotStore.State.InitialFailure -> HistoryPageResultDto(
                    loadStatus = HistoryLoadStatusDto.INITIAL_FAILURE,
                    refreshStatus = HistoryRefreshStatusDto.REFRESH_FAILED,
                    filterTier = toFilterTierDto(filterSpec.tier),
                    hideWirelessCharging = filterSpec.hideWirelessCharging,
                    isFilteringActive = filterSpec.isFilteringActive,
                    totalCount = 0,
                    hiddenCount = 0,
                    hasMore = false,
                    nextOffset = null,
                    items = emptyList()
                )
                is HistorySnapshotStore.State.Content -> {
                    val grouped = historySessionGroups(
                        sessions = state.sessions,
                        filter = filterSpec,
                        utcDayLabel = { ts -> historyDayHeading(ts, clock, false, zone) },
                        dayLabel = { ts -> historyDayHeading(ts, legacyClock(clock), wallClockEncoding, zone) }
                    )
                    val flat = mutableListOf<HistorySessionRowDto>()
                    for ((dayLabel, entries) in grouped.groups) {
                        for (session in entries) {
                            flat.add(
                                HistorySessionRowDto(
                                    ref = toSessionRefDto(session.ref),
                                    key = toDeletedKeyDto(session.ref.toDeletedKey()),
                                    dayLabel = dayLabel,
                                    title = historySessionTitle(
                                        session.ref.kind,
                                        session.firstPercentage,
                                        session.lastPercentage
                                    ),
                                    timeRange = historySessionTimeRange(
                                        session.ref.firstTimestamp,
                                        session.ref.lastTimestamp,
                                        wallClockEncoding && !session.usesUtcTime,
                                        zone
                                    ),
                                    durationText = DurationToText(session.duration),
                                    duration = session.duration,
                                    firstPercentage = session.firstPercentage.toLong(),
                                    lastPercentage = session.lastPercentage.toLong(),
                                    chargeSource = toChargeSourceDto(session.chargeSource),
                                    usesUtcTime = session.usesUtcTime,
                                    isShortZeroChange = session.isShortZeroChange
                                )
                            )
                        }
                    }
                    val safeOffset = offset.toInt().coerceIn(0, flat.size)
                    val safeLimit = limit.toInt().coerceAtLeast(1)
                    val end = minOf(flat.size, safeOffset + safeLimit)
                    val slice = if (safeOffset < end) flat.subList(safeOffset, end) else emptyList()
                    val refreshStatus = when (state.refresh) {
                        HistorySnapshotStore.Refresh.Fresh -> HistoryRefreshStatusDto.FRESH
                        HistorySnapshotStore.Refresh.Refreshing -> HistoryRefreshStatusDto.REFRESHING
                        HistorySnapshotStore.Refresh.RefreshFailed -> HistoryRefreshStatusDto.REFRESH_FAILED
                    }
                    HistoryPageResultDto(
                        loadStatus = HistoryLoadStatusDto.READY,
                        refreshStatus = refreshStatus,
                        filterTier = toFilterTierDto(filterSpec.tier),
                        hideWirelessCharging = filterSpec.hideWirelessCharging,
                        isFilteringActive = filterSpec.isFilteringActive,
                        totalCount = flat.size.toLong(),
                        hiddenCount = grouped.hiddenCount.toLong(),
                        hasMore = end < flat.size,
                        nextOffset = if (end < flat.size) end.toLong() else null,
                        items = slice
                    )
                }
            }
        }
    }

    override fun setHistoryFilter(
        tier: HistoryFilterTierDto,
        hideWirelessCharging: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        launchCallback(callback) {
            val domainTier = when (tier) {
                HistoryFilterTierDto.OFF -> HistoryFilterTier.OFF
                HistoryFilterTierDto.STANDARD -> HistoryFilterTier.STANDARD
                HistoryFilterTierDto.EXTENDED -> HistoryFilterTier.EXTENDED
            }
            BatteryStatsProvider.setHistoryFilterSpec(
                HistoryFilterSpec(tier = domainTier, hideWirelessCharging = hideWirelessCharging)
            )
        }
    }

    override fun deleteHistorySessions(
        keys: List<DeletedSessionKeyDto>,
        callback: (Result<Boolean>) -> Unit
    ) {
        val domainKeys = keys.map {
            DeletedSessionKey(
                kind = toDomainKind(it.kind),
                firstTimestamp = it.firstTimestamp,
                lastTimestamp = it.lastTimestamp,
                digest = it.digest
            )
        }
        BatteryStatsRecorder.deleteHistorySessions(appContext, domainKeys) { succeeded ->
            callback(Result.success(succeeded))
        }
    }

    override fun getHistoryDetail(
        ref: SessionRefDto,
        plotWidthDp: Double,
        forceRefresh: Boolean,
        callback: (Result<HistoryDetailDto>) -> Unit
    ) {
        launchCallback(callback) {
            val store = BatteryHistoryLoader.get(appContext)
            var state = if (forceRefresh) store.warm() else store.current()
            if (state is HistorySnapshotStore.State.InitialLoading) {
                store.warm()
                state = withTimeoutOrNull(6_000L) {
                    store.states.first { it !is HistorySnapshotStore.State.InitialLoading }
                } ?: store.current()
            }
            val readFailed = state is HistorySnapshotStore.State.InitialFailure ||
                (state as? HistorySnapshotStore.State.Content)?.refresh == HistorySnapshotStore.Refresh.RefreshFailed

            val content = state as? HistorySnapshotStore.State.Content
                ?: return@launchCallback HistoryDetailDto(
                    status = if (readFailed) HistoryDetailStatusDto.FAILED else HistoryDetailStatusDto.LOADING,
                    readFailed = readFailed,
                    firstPercentage = 0,
                    lastPercentage = 0,
                    duration = 0,
                    chartFailed = false,
                    statsFailed = false,
                    continuousCharging = false
                )

            val domainRef = toDomainSessionRef(ref)
            val ready = content.loaded
            val summary = store.resolveSummary(ready, domainRef)
                ?: return@launchCallback HistoryDetailDto(
                    status = HistoryDetailStatusDto.UNAVAILABLE,
                    readFailed = readFailed,
                    firstPercentage = 0,
                    lastPercentage = 0,
                    duration = 0,
                    chartFailed = false,
                    statsFailed = false,
                    continuousCharging = false
                )
            val session = store.resolve(ready, domainRef)
                ?: return@launchCallback HistoryDetailDto(
                    status = HistoryDetailStatusDto.UNAVAILABLE,
                    readFailed = readFailed,
                    firstPercentage = 0,
                    lastPercentage = 0,
                    duration = 0,
                    chartFailed = false,
                    statsFailed = false,
                    continuousCharging = false
                )
            val input = store.chartInput(ready, session)
                ?: return@launchCallback HistoryDetailDto(
                    status = HistoryDetailStatusDto.UNAVAILABLE,
                    readFailed = readFailed,
                    firstPercentage = 0,
                    lastPercentage = 0,
                    duration = 0,
                    chartFailed = false,
                    statsFailed = false,
                    continuousCharging = false
                )

            val detailSource = HistoryDetailSource(ready, session, input)
            var chartFailed = false
            val chartDto = try {
                val historyChart = detailSource.loadChart {}
                toHistoryChartDto(historyChart, plotWidthDp.toFloat())
            } catch (_: Exception) {
                chartFailed = true
                null
            }

            var statsFailed = false
            var continuousCharging = false
            var chargingAnalysisDto: ChargingAnalysisDto? = null
            var powerAnalysisDto: PowerConsumptionAnalysisDto? = null
            try {
                val analysisInput = ready.snapshot.analysisInput(session, GetTimeStamp())
                val analyzer = analysisInput.analyzer()
                val capacityMah = BatteryStatsProvider.getBatteryDesignCapacity(appContext)
                when (domainRef.kind) {
                    SessionKind.CHARGING -> {
                        continuousCharging = (1 until session.samples.size).all { index ->
                            session.samples[index].millisSince(session.samples[index - 1]) <= HISTORY_GAP_SECONDS * 1000
                        }
                        val report = analyzer.analyzeCharging()
                        val asOf = formatHistoryTime(domainRef.lastTimestamp, usesUtcTime = summary.usesUtcTime)
                        chargingAnalysisDto = ChargingAnalysisDto(
                            chargingStats = toReportDto(report.chargingStats),
                            batteryHealth = toHealthDto(report.batteryHealth, asOf = asOf)
                        )
                    }
                    SessionKind.DISCHARGING -> {
                        val report = analyzer.analyzePowerConsumption(capacityMah)
                        powerAnalysisDto = toPowerConsumptionDto(report)
                    }
                }
            } catch (_: Exception) {
                statsFailed = true
            }

            val zone = TimeZone.getDefault()
            val dateRange = historyRange(domainRef.firstTimestamp, domainRef.lastTimestamp) { ts, pattern ->
                formatHistoryTime(ts, pattern, summary.usesUtcTime, zone)
            }
            HistoryDetailDto(
                status = HistoryDetailStatusDto.READY,
                readFailed = readFailed,
                ref = ref,
                headline = historySessionHeadline(
                    domainRef.kind,
                    summary.firstPercentage,
                    summary.lastPercentage
                ),
                dateRange = dateRange,
                firstPercentage = summary.firstPercentage.toLong(),
                lastPercentage = summary.lastPercentage.toLong(),
                duration = summary.duration,
                chart = chartDto,
                chartFailed = chartFailed,
                statsFailed = statsFailed,
                continuousCharging = continuousCharging,
                chargingAnalysis = chargingAnalysisDto,
                powerAnalysis = powerAnalysisDto
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun getSettings(callback: (Result<AppSettingsDto>) -> Unit) {
        launchCallback(callback) {
            val pkgInfo = appContext.packageManager.getPackageInfo(
                appContext.packageName,
                PackageManager.GET_META_DATA
            )
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                pkgInfo.versionCode.toLong()
            }
            AppSettingsDto(
                preciseCurrent = BatteryStatsProvider.isPreciseCurrent(),
                floatMonitorRunning = FloatMonitorService.isServiceCreated(),
                accessibilityEnabled = BackgroundService.isServiceCreated(),
                currentAdjusted = BatteryStatsProvider.isCurrentAdjusted(),
                liquidGlassMode = BatteryStatsProvider.getUiLiquidGlassMode(),
                themeMode = BatteryStatsProvider.getUiThemeMode(),
                versionName = pkgInfo.versionName ?: "2.0.0",
                versionCode = versionCode
            )
        }
    }

    override fun setPreciseCurrent(enabled: Boolean) {
        BatteryStatsProvider.setPreciseCurrent(enabled)
    }

    override fun setLiquidGlassMode(mode: String) {
        BatteryStatsProvider.setUiLiquidGlassMode(mode)
    }

    override fun setThemeMode(mode: String) {
        BatteryStatsProvider.setUiThemeMode(mode)
    }

    override fun deleteAllHistoryData(callback: (Result<Boolean>) -> Unit) {
        BatteryStatsRecorder.deleteHistoryData(appContext) { succeeded ->
            callback(Result.success(succeeded))
        }
    }

    override fun getCurrentCalibration(markAdjusted: Boolean): CurrentCalibrationDto {
        if (markAdjusted) {
            BatteryStatsProvider.setCurrentAdjusted(true)
        }
        return readCalibrationDto()
    }

    override fun setCurrentReverse(value: Boolean): CurrentCalibrationDto {
        BatteryStatsProvider.setCurrentReverse(value)
        return readCalibrationDto()
    }

    override fun setCurrentUnitUA(value: Boolean): CurrentCalibrationDto {
        BatteryStatsProvider.setCurrentUnitUA(value)
        return readCalibrationDto()
    }

    override fun setDualBattery(value: Boolean): CurrentCalibrationDto {
        BatteryStatsProvider.setDualBattery(value)
        return readCalibrationDto()
    }

    override fun autoAdjustCurrent(): CurrentCalibrationDto {
        val current = BatteryStatsProvider.getBatteryCurrent(appContext, BatteryStatsProvider.isCurrentUnitUA())
        val status = BatteryStatsProvider.getBatteryStatus(appContext)
        if ((status != BatteryManager.BATTERY_STATUS_CHARGING && current > 0) ||
            (status == BatteryManager.BATTERY_STATUS_CHARGING && current < 0)
        ) {
            BatteryStatsProvider.setCurrentReverse(!BatteryStatsProvider.isCurrentReverse())
        }
        if (current > 100000 || current < -100000) {
            BatteryStatsProvider.setCurrentUnitUA(true)
        } else if (current == 0) {
            BatteryStatsProvider.setCurrentUnitUA(false)
        }
        BatteryStatsProvider.setCurrentAdjusted(true)
        return readCalibrationDto()
    }

    override fun toggleFloatMonitor(): Boolean {
        if (FloatMonitorService.isServiceCreated()) {
            appContext.stopService(Intent(appContext, FloatMonitorService::class.java))
            return false
        }
        if (!Settings.canDrawOverlays(appContext)) {
            Toast.makeText(appContext, "请授权悬浮窗权限", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                data = Uri.fromParts("package", appContext.packageName, null)
            }
            launchExternalIntent(intent)
            return false
        }
        appContext.startService(Intent(appContext, FloatMonitorService::class.java))
        return true
    }

    override fun openAccessibilitySettings() {
        Toast.makeText(
            appContext,
            appContext.getString(
                R.string.enable_accessibility_service,
                appContext.getString(R.string.app_name)
            ),
            Toast.LENGTH_LONG
        ).show()
        launchExternalIntent(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    @SuppressLint("BatteryLife")
    override fun openIgnoreBatteryOptimization() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = ("package:" + appContext.packageName).toUri()
        }
        launchExternalIntent(intent)
    }

    override fun openBatteryUsageSettings() {
        launchExternalIntent(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
    }

    override fun exitAppExcludeFromRecents() {
        val activity = activityProvider() ?: return
        try {
            val activityManager = activity.getSystemService(ActivityManager::class.java)
            activityManager?.appTasks?.filterNotNull()?.forEach { task ->
                task.setExcludeFromRecents(true)
            }
        } catch (_: Exception) {
        }
        activity.finish()
    }

    override fun resolveAppIconPaths(
        packageNames: List<String>,
        callback: (Result<Map<String, String>>) -> Unit
    ) {
        launchCallback(callback) {
            packageNames.distinct().map { pkg ->
                scope.async { pkg to iconCache.resolveIconPath(pkg) }
            }.awaitAll().toMap()
        }
    }

    private fun <T> launchCallback(callback: (Result<T>) -> Unit, block: suspend () -> T) {
        scope.launch {
            val result = runCatching { block() }
            mainHandler.post { callback(result) }
        }
    }

    private fun launchExternalIntent(intent: Intent) {
        val activity = activityProvider()
        if (activity != null) {
            activity.startActivity(intent)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        }
    }

    private fun readLiveSnapshot(): LiveBatterySnapshotDto {
        val current = BatteryStatsProvider.getBatteryCurrent(appContext)
        return LiveBatterySnapshotDto(
            serviceCreated = BackgroundService.isServiceCreated(),
            currentAdjusted = BatteryStatsProvider.isCurrentAdjusted(),
            preciseCurrent = BatteryStatsProvider.isPreciseCurrent(),
            currentUnitUA = BatteryStatsProvider.isCurrentUnitUA(),
            capacity = BatteryStatsProvider.getBatteryCapacity(appContext).toLong(),
            current = current.toLong(),
            power = (BatteryStatsProvider.getBatteryVoltage(appContext) * current / 1000).toLong(),
            temperature = BatteryStatsProvider.getBatteryTemperature(appContext).toLong(),
            batteryStatus = BatteryStatsProvider.getBatteryStatus(appContext).toLong()
        )
    }

    private fun readCalibrationDto(): CurrentCalibrationDto {
        val convertFromMicroamps = BatteryStatsProvider.isCurrentUnitUA()
        return CurrentCalibrationDto(
            batteryCurrent = BatteryStatsProvider.getBatteryCurrent(appContext, convertFromMicroamps).toLong(),
            batteryStatus = BatteryStatsProvider.getBatteryStatus(appContext).toLong(),
            currentReverse = BatteryStatsProvider.isCurrentReverse(),
            currentUnitUA = convertFromMicroamps,
            dualBattery = BatteryStatsProvider.isDualBattery(),
            currentAdjusted = BatteryStatsProvider.isCurrentAdjusted()
        )
    }

    private suspend fun toPowerConsumptionDto(report: PowerConsumptionReport): PowerConsumptionAnalysisDto {
        val sorted = report.appStats.entries
            .filter { it.key != "standby" }
            .sortedByDescending { it.value.averagePower.toLong() * it.value.duration }
        val entries = sorted.map { entry ->
            scope.async {
                val meta = iconCache.resolveAppMeta(entry.key)
                AppUsageEntryDto(
                    packageName = entry.key,
                    displayName = meta.displayName,
                    iconPath = meta.iconPath,
                    report = toReportDto(entry.value)
                )
            }
        }.awaitAll()
        return PowerConsumptionAnalysisDto(
            screenOn = ScreenPowerStatsDto(
                duration = report.screenOn.duration,
                usedPercentage = report.screenOn.usedPercentage.toLong(),
                averagePower = report.screenOn.averagePower.toLong()
            ),
            screenOff = ScreenPowerStatsDto(
                duration = report.screenOff.duration,
                usedPercentage = report.screenOff.usedPercentage.toLong(),
                averagePower = report.screenOff.averagePower.toLong()
            ),
            appEntries = entries
        )
    }

    private fun toHealthDto(health: BatteryHealthReport, asOf: String?): BatteryHealthDto {
        val statusHealth = when (BatteryStatsProvider.getBatteryHealth(appContext)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
            BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
            BatteryManager.BATTERY_HEALTH_DEAD -> "报废"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "故障"
            else -> "未知"
        }
        return BatteryHealthDto(
            sampleSize = health.sampleSize.toLong(),
            totalChargedPercentage = health.totalChargedPercentage.toLong(),
            totalChargedCapacity = health.totalChargedCapacity.toLong(),
            estimatingCapacity = health.estimatingCapacity.toLong(),
            device = DeviceInfoDto(
                capacityMah = BatteryStatsProvider.getBatteryDesignCapacity(appContext).toLong(),
                healthText = statusHealth,
                technology = BatteryStatsProvider.getBatteryTechnology(appContext),
                cycles = BatteryStatsProvider.getBatteryCycleCount(appContext).toLong()
            ),
            asOf = asOf
        )
    }

    private fun toReportDto(report: BatteryStatsReport): BatteryStatsReportDto =
        BatteryStatsReportDto(
            duration = report.duration,
            percentageDifference = report.percentageDifference.toLong(),
            averagePower = report.averagePower.toLong(),
            maxPower = report.maxPower.toLong(),
            averageTemperature = report.averageTemperature.toLong(),
            maxTemperature = report.maxTemperature.toLong(),
            percentageDataPoints = toChartPoints(report.percentageDataPoints),
            powerDataPoints = toChartPoints(report.powerDataPoints),
            temperatureDataPoints = toChartPoints(report.temperatureDataPoints)
        )

    private fun toChartPoints(raw: List<Pair<Float, Float>>): List<ChartPointDto> =
        simplifyLttb(normalizePoints(raw)).map { (x, y) ->
            ChartPointDto(x = x.toDouble(), y = y.toDouble())
        }

    private fun normalizePoints(dataPoints: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (dataPoints.size <= 1) return dataPoints
        val normalized = mutableListOf<Pair<Float, Float>>()
        for (point in dataPoints.sortedBy { it.first }) {
            if (normalized.isNotEmpty() && normalized.last().first == point.first) {
                normalized[normalized.lastIndex] = point
            } else {
                normalized.add(point)
            }
        }
        return normalized
    }

    private fun simplifyLttb(dataPoints: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (dataPoints.size <= MAX_CHART_SIMPLIFIED_POINTS) return dataPoints
        val simplified = mutableListOf<Pair<Float, Float>>()
        simplified.add(dataPoints.first())
        val bucketSize = (dataPoints.size - 2).toDouble() / (MAX_CHART_SIMPLIFIED_POINTS - 2)
        var selectedIndex = 0
        for (bucketIndex in 0 until MAX_CHART_SIMPLIFIED_POINTS - 2) {
            val avgStart = ((bucketIndex + 1) * bucketSize).toInt() + 1
            val avgEnd = minOf(((bucketIndex + 2) * bucketSize).toInt() + 1, dataPoints.size)
            var averageX = 0.0
            var averageY = 0.0
            val avgLength = avgEnd - avgStart
            if (avgLength > 0) {
                for (i in avgStart until avgEnd) {
                    averageX += dataPoints[i].first
                    averageY += dataPoints[i].second
                }
                averageX /= avgLength
                averageY /= avgLength
            } else {
                averageX = dataPoints.last().first.toDouble()
                averageY = dataPoints.last().second.toDouble()
            }
            val rangeStart = (bucketIndex * bucketSize).toInt() + 1
            val rangeEnd = minOf(((bucketIndex + 1) * bucketSize).toInt() + 1, dataPoints.size - 1)
            val anchor = dataPoints[selectedIndex]
            var maxArea = -1.0
            var nextIndex = rangeStart
            for (i in rangeStart until rangeEnd) {
                val candidate = dataPoints[i]
                val area = abs(
                    (anchor.first - averageX) * (candidate.second - anchor.second) -
                        (anchor.first - candidate.first) * (averageY - anchor.second)
                ) * 0.5
                if (area > maxArea) {
                    maxArea = area
                    nextIndex = i
                }
            }
            simplified.add(dataPoints[nextIndex])
            selectedIndex = nextIndex
        }
        simplified.add(dataPoints.last())
        return simplified
    }

    private fun toHistoryChartDto(chart: HistoryChart, plotWidthDp: Float): HistoryBatteryChartDto {
        val visual = chart.layout(plotWidthDp)
        val zone = TimeZone.getDefault()
        val sameDay = formatHistoryTime(chart.wallTimeAt(chart.start), "yyyyMMdd", chart.usesUtcTime, zone) ==
            formatHistoryTime(chart.wallTimeAt(chart.end), "yyyyMMdd", chart.usesUtcTime, zone)
        val tickPattern = when {
            chart.durationSeconds < 120 -> "HH:mm:ss"
            sameDay -> "HH:mm"
            else -> "M/d HH:mm"
        }
        return HistoryBatteryChartDto(
            start = chart.start.toDouble(),
            end = chart.end.toDouble(),
            usesUtcTime = chart.usesUtcTime,
            durationSeconds = chart.durationSeconds,
            contextRuns = visual.contextRuns.filter { it.size > 1 }.map { run ->
                HistorySampleRunDto(
                    points = run.map { HistorySampleDto(it.chartTime.toDouble(), it.percentage.toLong()) }
                )
            },
            selectedSegments = visual.selectedSegments.map { seg ->
                HistoryChartSegmentDto(
                    network = toNetworkDto(seg.network),
                    points = seg.samples.map { HistorySampleDto(it.chartTime.toDouble(), it.percentage.toLong()) }
                )
            },
            isolatedPoints = visual.isolatedPoints.map { marker ->
                HistoryChartMarkerDto(
                    network = toNetworkDto(marker.network),
                    point = HistorySampleDto(marker.sample.chartTime.toDouble(), marker.sample.percentage.toLong())
                )
            },
            endpoints = visual.endpoints.map { marker ->
                HistoryChartMarkerDto(
                    network = toNetworkDto(marker.network),
                    point = HistorySampleDto(marker.sample.chartTime.toDouble(), marker.sample.percentage.toLong())
                )
            },
            networks = visual.networks.map(::toNetworkDto),
            ticks = chart.tickTimes().map { pos ->
                HistoryChartTickDto(
                    position = pos.toDouble(),
                    label = formatHistoryTime(chart.wallTimeAt(pos), tickPattern, chart.usesUtcTime, zone)
                )
            }
        )
    }

    private fun formatHistoryTime(
        timestamp: Long,
        pattern: String = "MM-dd HH:mm",
        usesUtcTime: Boolean = false,
        zone: TimeZone = TimeZone.getDefault()
    ): String = historyTime(timestamp, !usesUtcTime && legacyWallClockEncoding(), zone, pattern)

    private fun toFilterTierDto(tier: HistoryFilterTier): HistoryFilterTierDto = when (tier) {
        HistoryFilterTier.OFF -> HistoryFilterTierDto.OFF
        HistoryFilterTier.STANDARD -> HistoryFilterTierDto.STANDARD
        HistoryFilterTier.EXTENDED -> HistoryFilterTierDto.EXTENDED
    }

    private fun toChargeSourceDto(source: ChargeSource): ChargeSourceDto = when (source) {
        ChargeSource.UNKNOWN -> ChargeSourceDto.UNKNOWN
        ChargeSource.WIRED -> ChargeSourceDto.WIRED
        ChargeSource.WIRELESS -> ChargeSourceDto.WIRELESS
    }

    private fun toNetworkDto(network: HistoryNetwork): HistoryNetworkDto = when (network) {
        HistoryNetwork.WLAN -> HistoryNetworkDto.WLAN
        HistoryNetwork.CELLULAR -> HistoryNetworkDto.CELLULAR
        HistoryNetwork.OFFLINE -> HistoryNetworkDto.OFFLINE
    }

    private fun toSessionRefDto(ref: SessionRef): SessionRefDto = SessionRefDto(
        kind = if (ref.kind == SessionKind.CHARGING) SessionKindDto.CHARGING else SessionKindDto.DISCHARGING,
        firstTimestamp = ref.firstTimestamp,
        lastTimestamp = ref.lastTimestamp,
        sampleCount = ref.sampleCount.toLong(),
        digest = ref.digest,
        previousDigest = ref.previousDigest,
        followingDigest = ref.followingDigest,
        startBoundary = toBoundaryDto(ref.start),
        endBoundary = toBoundaryDto(ref.end)
    )

    private fun toDomainSessionRef(dto: SessionRefDto): SessionRef = SessionRef(
        kind = toDomainKind(dto.kind),
        firstTimestamp = dto.firstTimestamp,
        lastTimestamp = dto.lastTimestamp,
        sampleCount = dto.sampleCount.toInt(),
        digest = dto.digest,
        previousDigest = dto.previousDigest,
        followingDigest = dto.followingDigest,
        start = toDomainBoundary(dto.startBoundary),
        end = toDomainBoundary(dto.endBoundary)
    )

    private fun toDeletedKeyDto(key: DeletedSessionKey): DeletedSessionKeyDto = DeletedSessionKeyDto(
        kind = if (key.kind == SessionKind.CHARGING) SessionKindDto.CHARGING else SessionKindDto.DISCHARGING,
        firstTimestamp = key.firstTimestamp,
        lastTimestamp = key.lastTimestamp,
        digest = key.digest
    )

    private fun toDomainKind(kind: SessionKindDto): SessionKind = when (kind) {
        SessionKindDto.CHARGING -> SessionKind.CHARGING
        SessionKindDto.DISCHARGING -> SessionKind.DISCHARGING
    }

    private fun toBoundaryDto(boundary: SessionBoundary): SessionBoundaryDto = when (boundary) {
        SessionBoundary.STATE_CHANGE -> SessionBoundaryDto.STATE_CHANGE
        SessionBoundary.GAP -> SessionBoundaryDto.GAP
        SessionBoundary.UNKNOWN -> SessionBoundaryDto.UNKNOWN
        SessionBoundary.RETENTION -> SessionBoundaryDto.RETENTION
        SessionBoundary.LATEST -> SessionBoundaryDto.LATEST
    }

    private fun toDomainBoundary(dto: SessionBoundaryDto): SessionBoundary = when (dto) {
        SessionBoundaryDto.STATE_CHANGE -> SessionBoundary.STATE_CHANGE
        SessionBoundaryDto.GAP -> SessionBoundary.GAP
        SessionBoundaryDto.UNKNOWN -> SessionBoundary.UNKNOWN
        SessionBoundaryDto.RETENTION -> SessionBoundary.RETENTION
        SessionBoundaryDto.LATEST -> SessionBoundary.LATEST
    }
}
