import 'package:altocumulus/app/altocumulus_app.dart';
import 'package:altocumulus/app/app_theme.dart';
import 'package:altocumulus/bridge/altocumulus_repository.dart';
import 'package:altocumulus/views/settings/settings_page.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart';

class _M3FakeRepository extends AltocumulusRepository {
  bool preciseCurrent = false;
  bool floatMonitorRunning = false;
  String savedGlass = 'ultra';
  String savedTheme = 'system';
  bool clearedHistory = false;
  bool reverse = false;
  bool unitUA = false;
  bool dualBattery = false;
  int autoAdjustCalls = 0;

  @override
  Stream<void> get historyUpdates => const Stream<void>.empty();

  @override
  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot() async =>
      LiveBatterySnapshotDto(
        serviceCreated: true,
        currentAdjusted: true,
        preciseCurrent: preciseCurrent,
        currentUnitUA: unitUA,
        capacity: 82,
        current: -500,
        power: 2100,
        temperature: 33,
        batteryStatus: 3,
      );

  @override
  Future<HomeSummaryDto> getHomeSummary() async => HomeSummaryDto(
    snapshot: await getLiveBatterySnapshot(),
    usedPercentage: 18,
    screenOnDuration: 3600,
    remainingUsageTime: 18000,
    percentageDataPoints: [
      ChartPointDto(x: 0, y: 100),
      ChartPointDto(x: 1, y: 82),
    ],
  );

  @override
  Future<AppSettingsDto> getSettings() async => AppSettingsDto(
    preciseCurrent: preciseCurrent,
    floatMonitorRunning: floatMonitorRunning,
    accessibilityEnabled: true,
    currentAdjusted: true,
    liquidGlassMode: savedGlass,
    themeMode: savedTheme,
    versionName: '2.0.0',
    versionCode: 200000,
  );

  @override
  Future<void> setPreciseCurrent(bool enabled) async {
    preciseCurrent = enabled;
  }

  @override
  Future<void> setLiquidGlassMode(String mode) async {
    savedGlass = mode;
  }

  @override
  Future<void> setThemeMode(String mode) async {
    savedTheme = mode;
  }

  @override
  Future<bool> toggleFloatMonitor() async {
    floatMonitorRunning = !floatMonitorRunning;
    return floatMonitorRunning;
  }

  @override
  Future<bool> deleteAllHistoryData() async {
    clearedHistory = true;
    return true;
  }

  CurrentCalibrationDto _calDto() => CurrentCalibrationDto(
    batteryCurrent: unitUA ? -520 : -520000,
    batteryStatus: 3,
    currentReverse: reverse,
    currentUnitUA: unitUA,
    dualBattery: dualBattery,
    currentAdjusted: true,
  );

  @override
  Future<CurrentCalibrationDto> getCurrentCalibration({
    required bool markAdjusted,
  }) async => _calDto();

  @override
  Future<CurrentCalibrationDto> setCurrentReverse(bool value) async {
    reverse = value;
    return _calDto();
  }

  @override
  Future<CurrentCalibrationDto> setCurrentUnitUA(bool value) async {
    unitUA = value;
    return _calDto();
  }

  @override
  Future<CurrentCalibrationDto> setDualBattery(bool value) async {
    dualBattery = value;
    return _calDto();
  }

  @override
  Future<CurrentCalibrationDto> autoAdjustCurrent() async {
    autoAdjustCalls++;
    return _calDto();
  }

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
  }) async => HistoryPageResultDto(
    loadStatus: HistoryLoadStatusDto.ready,
    refreshStatus: HistoryRefreshStatusDto.fresh,
    filterTier: HistoryFilterTierDto.off,
    hideWirelessCharging: false,
    isFilteringActive: false,
    totalCount: 0,
    hiddenCount: 0,
    hasMore: false,
    items: const [],
  );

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
  Future<void> openAccessibilitySettings() async {}

  @override
  Future<void> openIgnoreBatteryOptimization() async {}

  @override
  Future<void> openBatteryUsageSettings() async {}

  @override
  Future<void> exitAppExcludeFromRecents() async {}

  @override
  Future<Map<String, String>> resolveAppIconPaths(
    List<String> packageNames,
  ) async => const {};
}

void main() {
  testWidgets('large text keeps appearance and version values readable', (
    tester,
  ) async {
    tester.view
      ..physicalSize = const Size(320, 640)
      ..devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpWidget(AltocumulusApp(repository: _M3FakeRepository()));
    await tester.pumpAndSettle();
    await tester.tap(find.text('设置'));
    await tester.pumpAndSettle();

    final appearance = find.text('跟随系统');
    expect(
      tester.renderObject<RenderParagraph>(appearance).didExceedMaxLines,
      isFalse,
    );
    expect(
      tester.getTopLeft(appearance).dy,
      greaterThanOrEqualTo(tester.getBottomLeft(find.text('外观模式')).dy),
    );
    await tester.tap(appearance);
    await tester.pumpAndSettle();
    expect(find.text('深色'), findsOneWidget);
    await tester.tap(find.text('深色'));
    await tester.pumpAndSettle();

    final version = find.text('v2.0.0 (200000)');
    await tester.scrollUntilVisible(
      version,
      200,
      scrollable: find.byType(Scrollable).last,
    );
    expect(
      tester.renderObject<RenderParagraph>(version).didExceedMaxLines,
      isFalse,
    );
    expect(
      tester.getTopLeft(version).dy,
      greaterThanOrEqualTo(tester.getBottomLeft(find.text('版本信息')).dy),
    );
  });

  testWidgets(
    'Settings switches glass/theme modes, clears history via dialog, and navigates to CurrentAdjustPage',
    (tester) async {
      final repo = _M3FakeRepository();
      final themeController = AppThemeController();
      addTearDown(themeController.dispose);

      await tester.pumpWidget(
        AltocumulusApp(repository: repo, themeController: themeController),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.text('设置'));
      await tester.pumpAndSettle();

      expect(find.text('液态玻璃档位'), findsOneWidget);
      expect(find.bySemanticsLabel('精准电流显示'), findsOneWidget);
      expect(
        tester.getTopLeft(find.text('电流调整与校准')).dy,
        lessThan(tester.getTopLeft(find.text('精准电流显示')).dy),
      );
      const unitNote = '开启时显示 mA / mW，关闭时显示 A / W';

      final appearanceRow = find.widgetWithText(DecorationListItem, '外观模式');
      final plainGap =
          tester.getRect(find.text('电流与测量')).top -
          tester.getRect(appearanceRow).bottom;
      final footerGap =
          tester.getRect(find.text('附加功能')).top -
          tester.getRect(find.text(unitNote)).bottom;
      expect(footerGap, closeTo(plainGap, 0.01));
      expect(find.widgetWithText(ListFooter, unitNote), findsOneWidget);
      expect(find.text('已校准'), findsNothing);
      expect(find.text('运行中'), findsNothing);
      expect(find.text('打开'), findsNothing);
      expect(find.text('前往'), findsNothing);
      expect(find.text('适配不同设备的充放电电流正负号、单位及双电芯倍率'), findsNothing);
      expect(find.text('在屏幕上叠加显示实时功耗、电流与温度'), findsNothing);
      expect(find.text('打开 Android 系统原生耗电详情页面'), findsNothing);
      expect(find.text('减少系统后台冻结导致的历史记录中断'), findsNothing);
      expect(find.text('清空本地电池采样数据库，保留校准设置'), findsNothing);

      expect(find.text('标准'), findsNothing);
      await tester.tap(find.text('液态玻璃档位'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('标准'));
      await tester.pumpAndSettle();
      expect(repo.savedGlass, 'standard');
      expect(themeController.liquidGlassMode, LiquidGlassMode.standard);

      expect(find.text('深色'), findsNothing);
      await tester.tap(find.text('外观模式'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('深色'));
      await tester.pumpAndSettle();
      expect(repo.savedTheme, 'dark');
      expect(themeController.themeMode, ThemeMode.dark);

      final settingsScrollable = find.byType(Scrollable).last;
      await tester.scrollUntilVisible(
        find.text('v2.0.0 (200000)'),
        200,
        scrollable: settingsScrollable,
      );
      expect(find.text('v2.0.0 (200000)'), findsOneWidget);

      await tester.ensureVisible(find.text('清除全部历史数据'));
      await tester.pumpAndSettle();
      expect(
        find.widgetWithText(ListFooter, '无障碍权限用于采集应用切换与充放电历史记录'),
        findsOneWidget,
      );
      final clearOption = find.text('清除全部历史数据');
      final clearTitle = tester.widget<Text>(clearOption);
      expect(clearTitle.style?.fontWeight, FontWeight.w400);
      final clearPosition = tester.getTopLeft(clearOption);
      await tester.tap(clearOption);
      await tester.pumpAndSettle();
      await tester.tap(find.text('清除'));
      await tester.pumpAndSettle();
      expect(repo.clearedHistory, isTrue);

      final banner = find.text('已清除全部历史数据');
      expect(
        find.descendant(of: find.byType(BannerHost), matching: banner),
        findsOneWidget,
      );
      expect(
        find.descendant(of: find.byType(SettingsPage), matching: banner),
        findsNothing,
      );
      expect(tester.getTopLeft(clearOption), clearPosition);

      final calibrationOption = find.text('电流调整与校准');
      await tester.scrollUntilVisible(
        calibrationOption,
        -200,
        scrollable: settingsScrollable,
      );
      await Scrollable.ensureVisible(
        tester.element(calibrationOption),
        alignment: 0.35,
      );
      await tester.pumpAndSettle();
      await tester.tap(calibrationOption);
      await tester.pumpAndSettle();
      expect(find.text('-520000 µA'), findsOneWidget);
      expect(find.widgetWithText(ListHeader, '校准参数'), findsOneWidget);
      expect(find.byType(Switch), findsNWidgets(3));
      final reverseLabel = tester.getSemantics(find.byType(Switch).first).label;
      expect(RegExp('电流符号反转').allMatches(reverseLabel), hasLength(1));
      expect(banner.hitTestable(), findsOneWidget);
      await tester.pump(BannerLevel.info.duration);
      await tester.pumpAndSettle();
      expect(banner, findsNothing);

      await tester.ensureVisible(find.text('自动校准电流参数'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('自动校准电流参数'));
      await tester.pumpAndSettle();
      expect(repo.autoAdjustCalls, 1);
    },
  );
}
