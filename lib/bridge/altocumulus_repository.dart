import 'dart:async';

import 'generated/altocumulus_api.g.dart';

export 'generated/altocumulus_api.g.dart';

abstract class AltocumulusRepository {
  Stream<void> get historyUpdates;

  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot();

  Future<HomeSummaryDto> getHomeSummary({
    required bool includeUsageReport,
    required bool includeChargingSummary,
    required bool include24hChartOnly,
  });

  Future<PowerConsumptionAnalysisDto> getPowerConsumptionAnalysis();

  Future<ChargingAnalysisDto> getChargingAnalysis();

  Future<HistoryPageResultDto> getHistoryPage({
    required int offset,
    required int limit,
    required bool forceRefresh,
  });

  Future<void> setHistoryFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  });

  Future<bool> deleteHistorySessions(List<DeletedSessionKeyDto> keys);

  Future<HistoryDetailDto> getHistoryDetail({
    required SessionRefDto ref,
    required double plotWidthDp,
    required bool forceRefresh,
  });

  Future<AppSettingsDto> getSettings();

  Future<void> setPreciseCurrent(bool enabled);

  Future<void> setLiquidGlassMode(String mode);

  Future<void> setThemeMode(String mode);

  Future<bool> deleteAllHistoryData();

  Future<CurrentCalibrationDto> getCurrentCalibration({
    required bool markAdjusted,
  });

  Future<CurrentCalibrationDto> setCurrentReverse(bool value);

  Future<CurrentCalibrationDto> setCurrentUnitUA(bool value);

  Future<CurrentCalibrationDto> setDualBattery(bool value);

  Future<CurrentCalibrationDto> autoAdjustCurrent();

  Future<bool> toggleFloatMonitor();

  Future<void> openAccessibilitySettings();

  Future<void> openIgnoreBatteryOptimization();

  Future<void> openBatteryUsageSettings();

  Future<void> exitAppExcludeFromRecents();

  Future<Map<String, String>> resolveAppIconPaths(List<String> packageNames);

  void dispose() {}
}

class PigeonAltocumulusRepository extends AltocumulusRepository
    implements AltocumulusFlutterApi {
  PigeonAltocumulusRepository({AltocumulusHostApi? hostApi})
    : _hostApi = hostApi ?? AltocumulusHostApi() {
    AltocumulusFlutterApi.setUp(this);
  }

  final AltocumulusHostApi _hostApi;
  final _historyController = StreamController<void>.broadcast();

  @override
  Stream<void> get historyUpdates => _historyController.stream;

  @override
  void onHistoryStoreUpdated() {
    if (!_historyController.isClosed) {
      _historyController.add(null);
    }
  }

  @override
  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot() =>
      _hostApi.getLiveBatterySnapshot();

  @override
  Future<HomeSummaryDto> getHomeSummary({
    required bool includeUsageReport,
    required bool includeChargingSummary,
    required bool include24hChartOnly,
  }) => _hostApi.getHomeSummary(
    includeUsageReport: includeUsageReport,
    includeChargingSummary: includeChargingSummary,
    include24hChartOnly: include24hChartOnly,
  );

  @override
  Future<PowerConsumptionAnalysisDto> getPowerConsumptionAnalysis() =>
      _hostApi.getPowerConsumptionAnalysis();

  @override
  Future<ChargingAnalysisDto> getChargingAnalysis() =>
      _hostApi.getChargingAnalysis();

  @override
  Future<HistoryPageResultDto> getHistoryPage({
    required int offset,
    required int limit,
    required bool forceRefresh,
  }) => _hostApi.getHistoryPage(
    offset: offset,
    limit: limit,
    forceRefresh: forceRefresh,
  );

  @override
  Future<void> setHistoryFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  }) => _hostApi.setHistoryFilter(
    tier: tier,
    hideWirelessCharging: hideWirelessCharging,
  );

  @override
  Future<bool> deleteHistorySessions(List<DeletedSessionKeyDto> keys) =>
      _hostApi.deleteHistorySessions(keys);

  @override
  Future<HistoryDetailDto> getHistoryDetail({
    required SessionRefDto ref,
    required double plotWidthDp,
    required bool forceRefresh,
  }) => _hostApi.getHistoryDetail(
    ref: ref,
    plotWidthDp: plotWidthDp,
    forceRefresh: forceRefresh,
  );

  @override
  Future<AppSettingsDto> getSettings() => _hostApi.getSettings();

  @override
  Future<void> setPreciseCurrent(bool enabled) =>
      _hostApi.setPreciseCurrent(enabled);

  @override
  Future<void> setLiquidGlassMode(String mode) =>
      _hostApi.setLiquidGlassMode(mode);

  @override
  Future<void> setThemeMode(String mode) => _hostApi.setThemeMode(mode);

  @override
  Future<bool> deleteAllHistoryData() => _hostApi.deleteAllHistoryData();

  @override
  Future<CurrentCalibrationDto> getCurrentCalibration({
    required bool markAdjusted,
  }) => _hostApi.getCurrentCalibration(markAdjusted: markAdjusted);

  @override
  Future<CurrentCalibrationDto> setCurrentReverse(bool value) =>
      _hostApi.setCurrentReverse(value);

  @override
  Future<CurrentCalibrationDto> setCurrentUnitUA(bool value) =>
      _hostApi.setCurrentUnitUA(value);

  @override
  Future<CurrentCalibrationDto> setDualBattery(bool value) =>
      _hostApi.setDualBattery(value);

  @override
  Future<CurrentCalibrationDto> autoAdjustCurrent() =>
      _hostApi.autoAdjustCurrent();

  @override
  Future<bool> toggleFloatMonitor() => _hostApi.toggleFloatMonitor();

  @override
  Future<void> openAccessibilitySettings() =>
      _hostApi.openAccessibilitySettings();

  @override
  Future<void> openIgnoreBatteryOptimization() =>
      _hostApi.openIgnoreBatteryOptimization();

  @override
  Future<void> openBatteryUsageSettings() =>
      _hostApi.openBatteryUsageSettings();

  @override
  Future<void> exitAppExcludeFromRecents() =>
      _hostApi.exitAppExcludeFromRecents();

  @override
  Future<Map<String, String>> resolveAppIconPaths(List<String> packageNames) =>
      _hostApi.resolveAppIconPaths(packageNames);

  @override
  void dispose() {
    AltocumulusFlutterApi.setUp(null);
    unawaited(_historyController.close());
  }
}
