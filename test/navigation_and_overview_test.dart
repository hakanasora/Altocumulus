import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart';

import 'package:altocumulus/app/altocumulus_app.dart';
import 'package:altocumulus/bridge/altocumulus_repository.dart';

class FakeAltocumulusRepository extends AltocumulusRepository {
  int liveCalls = 0;
  int summaryCalls = 0;
  int currentMw = 3200;
  bool exitCalled = false;
  bool serviceCreated = true;
  bool hasChart = true;

  @override
  Stream<void> get historyUpdates => const Stream<void>.empty();

  @override
  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot() async {
    liveCalls++;
    return _snapshot();
  }

  LiveBatterySnapshotDto _snapshot() {
    return LiveBatterySnapshotDto(
      serviceCreated: serviceCreated,
      currentAdjusted: true,
      preciseCurrent: false,
      currentUnitUA: true,
      capacity: 84,
      current: -820 - liveCalls,
      power: currentMw + liveCalls * 10,
      temperature: 34,
      batteryStatus: 3,
    );
  }

  @override
  Future<HomeSummaryDto> getHomeSummary() async {
    summaryCalls++;
    return HomeSummaryDto(
      snapshot: _snapshot(),
      usedPercentage: 16,
      screenOnDuration: 7500,
      remainingUsageTime: 21600,
      percentageDataPoints: hasChart ? [
        ChartPointDto(x: 0, y: 100),
        ChartPointDto(x: 1, y: 92),
        ChartPointDto(x: 2, y: 84),
      ] : [],
    );
  }

  @override
  Future<AppSettingsDto> getSettings() async => AppSettingsDto(
    preciseCurrent: false,
    floatMonitorRunning: false,
    accessibilityEnabled: true,
    currentAdjusted: true,
    liquidGlassMode: 'ultra',
    themeMode: 'system',
    versionName: '2.0.0',
    versionCode: 200000,
  );

  @override
  Future<PowerConsumptionAnalysisDto> getPowerConsumptionAnalysis() =>
      Future.error(UnimplementedError());

  @override
  Future<ChargingAnalysisDto> getChargingAnalysis() =>
      Future.error(UnimplementedError());

  @override
  Future<HistoryPageResultDto> getHistoryPage({
    required int offset,
    required int limit,
    required bool forceRefresh,
  }) => Future.error(UnimplementedError());

  @override
  Future<void> setHistoryFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  }) async {}

  @override
  Future<bool> deleteHistorySessions(List<DeletedSessionKeyDto> keys) async =>
      true;

  @override
  Future<HistoryDetailDto> getHistoryDetail({
    required SessionRefDto ref,
    required double plotWidthDp,
    required bool forceRefresh,
  }) => Future.error(UnimplementedError());

  @override
  Future<void> setPreciseCurrent(bool enabled) async {}

  @override
  Future<void> setLiquidGlassMode(String mode) async {}

  @override
  Future<void> setThemeMode(String mode) async {}

  @override
  Future<bool> deleteAllHistoryData() async => true;

  @override
  Future<CurrentCalibrationDto> getCurrentCalibration({
    required bool markAdjusted,
  }) => Future.error(UnimplementedError());

  @override
  Future<CurrentCalibrationDto> setCurrentReverse(bool value) =>
      Future.error(UnimplementedError());

  @override
  Future<CurrentCalibrationDto> setCurrentUnitUA(bool value) =>
      Future.error(UnimplementedError());

  @override
  Future<CurrentCalibrationDto> setDualBattery(bool value) =>
      Future.error(UnimplementedError());

  @override
  Future<CurrentCalibrationDto> autoAdjustCurrent() =>
      Future.error(UnimplementedError());

  @override
  Future<bool> toggleFloatMonitor() async => false;

  @override
  Future<void> openAccessibilitySettings() async {}

  @override
  Future<void> openIgnoreBatteryOptimization() async {}

  @override
  Future<void> openBatteryUsageSettings() async {}

  @override
  Future<void> exitAppExcludeFromRecents() async {
    exitCalled = true;
  }

  @override
  Future<Map<String, String>> resolveAppIconPaths(
    List<String> packageNames,
  ) async => const {};
}

void main() {
  testWidgets('overview can scroll its final action above the floating dock', (
    tester,
  ) async {
    tester.view
      ..physicalSize = const Size(320, 640)
      ..devicePixelRatio = 1
      ..padding = const FakeViewPadding(top: 24, bottom: 24);
    addTearDown(tester.view.reset);
    final repository = FakeAltocumulusRepository()
      ..serviceCreated = false
      ..hasChart = false;
    await tester.pumpWidget(
      AltocumulusApp(
        repository: repository,
        powerAnalysisBuilder: (_) => const Center(child: Text('分析测试页面')),
      ),
    );
    await tester.pumpAndSettle();
    await tester.dragFrom(const Offset(120, 540), const Offset(0, -365));
    await tester.pumpAndSettle();

    final action = find.text('耗电分析');
    final dock = find.byType(NavigationDock);
    expect(tester.getBottomRight(action).dy, lessThan(tester.getTopLeft(dock).dy));
    await tester.tap(action);
    await tester.pumpAndSettle();
    expect(find.text('分析测试页面'), findsOneWidget);
  });

  testWidgets(
    '3-tab NavigationDock switches cleanly, pauses inactive polling, and keeps idle glass captures at 0',
    (tester) async {
      final repo = FakeAltocumulusRepository();

      await tester.pumpWidget(AltocumulusApp(repository: repo));
      await tester.pumpAndSettle();

      expect(find.text('84%'), findsOneWidget);
      expect(find.text('耗电分析'), findsOneWidget);
      expect(repo.summaryCalls, 1);
      expect(repo.liveCalls, 0);

      // Pump 1s while Overview tab is active -> live poll increments and updates without backdrop snapshot rebuilds.
      LiquidGlassHost.debugCaptures = 0;
      LiquidGlassHost.debugLastCapture = null;
      final callsBefore = repo.liveCalls;

      await tester.pump(const Duration(seconds: 1));
      await tester.pump();
      expect(repo.liveCalls, greaterThan(callsBefore));
      expect(LiquidGlassHost.debugLastCapture?.snapshots ?? 0, 0);

      for (var tick = 0; tick < 13; tick++) {
        await tester.pump(const Duration(seconds: 1));
        await tester.pump();
      }
      final callsBeforeSummary = repo.liveCalls;
      await tester.pump(const Duration(seconds: 1));
      await tester.pump();
      expect(repo.summaryCalls, 2);
      expect(repo.liveCalls, callsBeforeSummary);

      // Verify idle frame produces zero LiquidGlassHost captures.
      LiquidGlassHost.debugCaptures = 0;
      LiquidGlassHost.debugLastCapture = null;
      await tester.pump(const Duration(milliseconds: 16));
      expect(LiquidGlassHost.debugCaptures, 0);

      // Switch to History tab -> Overview polling must pause (TickerMode/PageActivityScope false).
      await tester.tap(find.text('历史'));
      await tester.pumpAndSettle();
      final callsWhileOnHistory = repo.liveCalls;
      await tester.pump(const Duration(seconds: 2));
      expect(repo.liveCalls, callsWhileOnHistory);

      // Switch to Settings tab cleanly.
      await tester.tap(find.text('设置'));
      await tester.pumpAndSettle();
    },
  );
}
