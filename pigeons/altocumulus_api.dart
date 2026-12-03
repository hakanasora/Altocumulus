import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/bridge/generated/altocumulus_api.g.dart',
    dartPackageName: 'altocumulus',
    kotlinOut:
        'android/app/src/main/java/altocumulus/battery/stats/bridge/AltocumulusApi.g.kt',
    kotlinOptions: KotlinOptions(package: 'altocumulus.battery.stats.bridge'),
  ),
)
enum SessionKindDto { charging, discharging }

enum SessionBoundaryDto { stateChange, gap, unknown, retention, latest }

enum HistoryNetworkDto { wlan, cellular, offline }

enum HistoryFilterTierDto { off, standard, extended }

enum ChargeSourceDto { unknown, wired, wireless }

enum HistoryLoadStatusDto { initialLoading, initialFailure, ready }

enum HistoryRefreshStatusDto { fresh, refreshing, refreshFailed }

enum HistoryDetailStatusDto { unavailable, loading, failed, ready }

class ChartPointDto {
  ChartPointDto({required this.x, required this.y});
  double x;
  double? y;
}

class BatteryStatsReportDto {
  BatteryStatsReportDto({
    required this.duration,
    required this.percentageDifference,
    required this.averagePower,
    required this.maxPower,
    required this.averageTemperature,
    required this.maxTemperature,
    required this.percentageDataPoints,
    required this.powerDataPoints,
    required this.temperatureDataPoints,
  });

  int duration;
  int percentageDifference;
  int? averagePower;
  int? maxPower;
  int averageTemperature;
  int maxTemperature;
  List<ChartPointDto> percentageDataPoints;
  List<ChartPointDto> powerDataPoints;
  List<ChartPointDto> temperatureDataPoints;
}

class ScreenPowerStatsDto {
  ScreenPowerStatsDto({
    required this.duration,
    required this.usedPercentage,
    required this.averagePower,
  });

  int duration;
  int usedPercentage;
  int? averagePower;
}

class AppUsageEntryDto {
  AppUsageEntryDto({
    required this.packageName,
    required this.displayName,
    this.iconPath,
    required this.report,
  });

  String packageName;
  String displayName;
  String? iconPath;
  BatteryStatsReportDto report;
}

class DeviceInfoDto {
  DeviceInfoDto({
    required this.capacityMah,
    required this.healthText,
    required this.technology,
    required this.cycles,
  });

  int capacityMah;
  String healthText;
  String technology;
  int cycles;
}

class BatteryHealthDto {
  BatteryHealthDto({
    required this.sampleSize,
    required this.totalChargedPercentage,
    required this.totalChargedCapacity,
    required this.estimatingCapacity,
    required this.device,
    this.asOf,
  });

  int sampleSize;
  int totalChargedPercentage;
  int totalChargedCapacity;
  int estimatingCapacity;
  DeviceInfoDto device;
  String? asOf;
}

class LiveBatterySnapshotDto {
  LiveBatterySnapshotDto({
    required this.serviceCreated,
    required this.currentAdjusted,
    required this.preciseCurrent,
    required this.currentUnitUA,
    required this.capacity,
    required this.current,
    required this.power,
    required this.temperature,
    required this.batteryStatus,
  });

  bool serviceCreated;
  bool currentAdjusted;
  bool preciseCurrent;
  bool currentUnitUA;
  int capacity;
  int? current;
  int? power;
  int temperature;
  int batteryStatus;
}

class ActiveChargingSummaryDto {
  ActiveChargingSummaryDto({
    required this.chargedPercentage,
    required this.duration,
    required this.averagePower,
  });

  int chargedPercentage;
  int duration;
  int? averagePower;
}

class HomeSummaryDto {
  HomeSummaryDto({
    required this.snapshot,
    required this.usedPercentage,
    required this.screenOnDuration,
    required this.remainingUsageTime,
    required this.percentageDataPoints,
    this.activeCharging,
  });

  LiveBatterySnapshotDto snapshot;
  int usedPercentage;
  int screenOnDuration;
  int remainingUsageTime;
  List<ChartPointDto> percentageDataPoints;
  ActiveChargingSummaryDto? activeCharging;
}

class PowerConsumptionAnalysisDto {
  PowerConsumptionAnalysisDto({
    required this.screenOn,
    required this.screenOff,
    required this.appEntries,
  });

  ScreenPowerStatsDto screenOn;
  ScreenPowerStatsDto screenOff;
  List<AppUsageEntryDto> appEntries;
}

class ChargingAnalysisDto {
  ChargingAnalysisDto({
    required this.chargingStats,
    required this.batteryHealth,
  });

  BatteryStatsReportDto chargingStats;
  BatteryHealthDto batteryHealth;
}

class DeletedSessionKeyDto {
  DeletedSessionKeyDto({
    required this.kind,
    required this.firstTimestamp,
    required this.lastTimestamp,
    required this.digest,
  });

  SessionKindDto kind;
  int firstTimestamp;
  int lastTimestamp;
  String digest;
}

class SessionRefDto {
  SessionRefDto({
    required this.kind,
    required this.firstTimestamp,
    required this.lastTimestamp,
    required this.sampleCount,
    required this.digest,
    this.previousDigest,
    this.followingDigest,
    required this.startBoundary,
    required this.endBoundary,
  });

  SessionKindDto kind;
  int firstTimestamp;
  int lastTimestamp;
  int sampleCount;
  String digest;
  String? previousDigest;
  String? followingDigest;
  SessionBoundaryDto startBoundary;
  SessionBoundaryDto endBoundary;
}

class HistorySessionRowDto {
  HistorySessionRowDto({
    required this.ref,
    required this.key,
    required this.dayLabel,
    required this.title,
    required this.timeRange,
    required this.durationText,
    required this.duration,
    required this.firstPercentage,
    required this.lastPercentage,
    required this.chargeSource,
    required this.usesUtcTime,
    required this.isShortZeroChange,
  });

  SessionRefDto ref;
  DeletedSessionKeyDto key;
  String dayLabel;
  String title;
  String timeRange;
  String durationText;
  int duration;
  int firstPercentage;
  int lastPercentage;
  ChargeSourceDto chargeSource;
  bool usesUtcTime;
  bool isShortZeroChange;
}

class HistoryPageResultDto {
  HistoryPageResultDto({
    required this.loadStatus,
    required this.refreshStatus,
    required this.filterTier,
    required this.hideWirelessCharging,
    required this.isFilteringActive,
    required this.totalCount,
    required this.hiddenCount,
    required this.hasMore,
    this.nextOffset,
    required this.items,
  });

  HistoryLoadStatusDto loadStatus;
  HistoryRefreshStatusDto refreshStatus;
  HistoryFilterTierDto filterTier;
  bool hideWirelessCharging;
  bool isFilteringActive;
  int totalCount;
  int hiddenCount;
  bool hasMore;
  int? nextOffset;
  List<HistorySessionRowDto> items;
}

class HistorySampleDto {
  HistorySampleDto({required this.chartTime, required this.percentage});
  double chartTime;
  int percentage;
}

class HistorySampleRunDto {
  HistorySampleRunDto({required this.points});
  List<HistorySampleDto> points;
}

class HistoryChartSegmentDto {
  HistoryChartSegmentDto({required this.network, required this.points});
  HistoryNetworkDto network;
  List<HistorySampleDto> points;
}

class HistoryChartMarkerDto {
  HistoryChartMarkerDto({required this.network, required this.point});
  HistoryNetworkDto network;
  HistorySampleDto point;
}

class HistoryChartTickDto {
  HistoryChartTickDto({required this.position, required this.label});
  double position;
  String label;
}

class HistoryBatteryChartDto {
  HistoryBatteryChartDto({
    required this.start,
    required this.end,
    required this.usesUtcTime,
    required this.durationSeconds,
    required this.contextRuns,
    required this.selectedSegments,
    required this.isolatedPoints,
    required this.endpoints,
    required this.networks,
    required this.ticks,
  });

  double start;
  double end;
  bool usesUtcTime;
  int durationSeconds;
  List<HistorySampleRunDto> contextRuns;
  List<HistoryChartSegmentDto> selectedSegments;
  List<HistoryChartMarkerDto> isolatedPoints;
  List<HistoryChartMarkerDto> endpoints;
  List<HistoryNetworkDto> networks;
  List<HistoryChartTickDto> ticks;
}

class HistoryDetailDto {
  HistoryDetailDto({
    required this.status,
    required this.readFailed,
    this.ref,
    this.headline,
    this.dateRange,
    required this.firstPercentage,
    required this.lastPercentage,
    required this.duration,
    this.chart,
    required this.chartFailed,
    required this.statsFailed,
    required this.continuousCharging,
    this.chargingAnalysis,
    this.powerAnalysis,
  });

  HistoryDetailStatusDto status;
  bool readFailed;
  SessionRefDto? ref;
  String? headline;
  String? dateRange;
  int firstPercentage;
  int lastPercentage;
  int duration;
  HistoryBatteryChartDto? chart;
  bool chartFailed;
  bool statsFailed;
  bool continuousCharging;
  ChargingAnalysisDto? chargingAnalysis;
  PowerConsumptionAnalysisDto? powerAnalysis;
}

class AppSettingsDto {
  AppSettingsDto({
    required this.preciseCurrent,
    required this.floatMonitorRunning,
    required this.accessibilityEnabled,
    required this.currentAdjusted,
    required this.liquidGlassMode,
    required this.themeMode,
    required this.versionName,
    required this.versionCode,
  });

  bool preciseCurrent;
  bool floatMonitorRunning;
  bool accessibilityEnabled;
  bool currentAdjusted;
  String liquidGlassMode;
  String themeMode;
  String versionName;
  int versionCode;
}

class CurrentCalibrationDto {
  CurrentCalibrationDto({
    required this.batteryCurrent,
    required this.batteryStatus,
    required this.currentReverse,
    required this.currentUnitUA,
    required this.dualBattery,
    required this.currentAdjusted,
  });

  int? batteryCurrent;
  int batteryStatus;
  bool currentReverse;
  bool currentUnitUA;
  bool dualBattery;
  bool currentAdjusted;
}

@HostApi()
abstract class AltocumulusHostApi {
  @asyncCallback
  LiveBatterySnapshotDto getLiveBatterySnapshot();

  @asyncCallback
  HomeSummaryDto getHomeSummary({
    required bool includeUsageReport,
    required bool includeChargingSummary,
    required bool include24hChartOnly,
  });

  @asyncCallback
  PowerConsumptionAnalysisDto getPowerConsumptionAnalysis();

  @asyncCallback
  ChargingAnalysisDto getChargingAnalysis();

  @asyncCallback
  HistoryPageResultDto getHistoryPage({
    required int offset,
    required int limit,
    required bool forceRefresh,
  });

  @asyncCallback
  void setHistoryFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  });

  @asyncCallback
  bool deleteHistorySessions(List<DeletedSessionKeyDto> keys);

  @asyncCallback
  HistoryDetailDto getHistoryDetail({
    required SessionRefDto ref,
    required double plotWidthDp,
    required bool forceRefresh,
  });

  @asyncCallback
  AppSettingsDto getSettings();

  void setPreciseCurrent(bool enabled);

  void setLiquidGlassMode(String mode);

  void setThemeMode(String mode);

  @asyncCallback
  bool deleteAllHistoryData();

  CurrentCalibrationDto getCurrentCalibration({required bool markAdjusted});

  CurrentCalibrationDto setCurrentReverse(bool value);

  CurrentCalibrationDto setCurrentUnitUA(bool value);

  CurrentCalibrationDto setDualBattery(bool value);

  CurrentCalibrationDto autoAdjustCurrent();

  bool toggleFloatMonitor();

  void openAccessibilitySettings();

  void openIgnoreBatteryOptimization();

  void openBatteryUsageSettings();

  void exitAppExcludeFromRecents();

  @asyncCallback
  Map<String, String> resolveAppIconPaths(List<String> packageNames);
}

@FlutterApi()
abstract class AltocumulusFlutterApi {
  void onHistoryStoreUpdated();
}
