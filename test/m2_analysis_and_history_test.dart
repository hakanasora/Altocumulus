import 'dart:async';
import 'dart:ui' show CheckedState;

import 'package:altocumulus/app/altocumulus_app.dart';
import 'package:altocumulus/bridge/altocumulus_repository.dart';
import 'package:altocumulus/ui/charts/cumulus_charts.dart';
import 'package:altocumulus/ui/formatters.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart' as prism;

class _M2FakeRepository extends AltocumulusRepository {
  final _historyUpdatesController = StreamController<void>.broadcast();
  HistoryFilterTierDto tier = HistoryFilterTierDto.off;
  bool hideWireless = false;
  int batteryStatus = 3;
  bool preciseCurrent = false;
  int? historyPageSize;
  final Set<int> failingHistoryOffsets = {};
  List<DeletedSessionKeyDto> lastDeleted = const [];
  double? lastPlotWidthDp;

  late final List<HistorySessionRowDto> _allRows = [
    _makeRow(
      kind: SessionKindDto.discharging,
      firstTs: 1000,
      lastTs: 4600,
      digest: 'd1',
      dayLabel: '今天',
      title: '屏幕放电',
      timeRange: '11月30日 23:35 - 12月1日 06:40',
      firstPct: 92,
      lastPct: 78,
      chargeSource: ChargeSourceDto.unknown,
    ),
    _makeRow(
      kind: SessionKindDto.charging,
      firstTs: 5000,
      lastTs: 7000,
      digest: 'c1',
      dayLabel: '今天',
      title: '无线充电',
      timeRange: '11:30 - 12:03',
      firstPct: 40,
      lastPct: 90,
      chargeSource: ChargeSourceDto.wireless,
    ),
  ];

  static HistorySessionRowDto _makeRow({
    required SessionKindDto kind,
    required int firstTs,
    required int lastTs,
    required String digest,
    required String dayLabel,
    required String title,
    required String timeRange,
    required int firstPct,
    required int lastPct,
    required ChargeSourceDto chargeSource,
  }) {
    final key = DeletedSessionKeyDto(
      kind: kind,
      firstTimestamp: firstTs,
      lastTimestamp: lastTs,
      digest: digest,
    );
    final ref = SessionRefDto(
      kind: kind,
      firstTimestamp: firstTs,
      lastTimestamp: lastTs,
      sampleCount: 24,
      digest: digest,
      startBoundary: SessionBoundaryDto.stateChange,
      endBoundary: SessionBoundaryDto.latest,
    );
    return HistorySessionRowDto(
      ref: ref,
      key: key,
      dayLabel: dayLabel,
      title: title,
      timeRange: timeRange,
      durationText: '1小时',
      duration: 3600,
      firstPercentage: firstPct,
      lastPercentage: lastPct,
      chargeSource: chargeSource,
      usesUtcTime: false,
      isShortZeroChange: false,
    );
  }

  @override
  Stream<void> get historyUpdates => _historyUpdatesController.stream;

  @override
  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot() async =>
      LiveBatterySnapshotDto(
        serviceCreated: true,
        currentAdjusted: true,
        preciseCurrent: preciseCurrent,
        currentUnitUA: true,
        capacity: 78,
        current: -600,
        power: 2400,
        temperature: 33,
        batteryStatus: batteryStatus,
      );

  @override
  Future<HomeSummaryDto> getHomeSummary() async => HomeSummaryDto(
    snapshot: await getLiveBatterySnapshot(),
    usedPercentage: 22,
    screenOnDuration: 5400,
    remainingUsageTime: 18000,
    percentageDataPoints: [
      ChartPointDto(x: 0, y: 100),
      ChartPointDto(x: 1, y: 88),
      ChartPointDto(x: 2, y: 78),
    ],
  );

  @override
  Future<PowerConsumptionAnalysisDto> getPowerConsumptionAnalysis() async =>
      PowerConsumptionAnalysisDto(
        screenOn: ScreenPowerStatsDto(
          duration: 5400,
          usedPercentage: 18,
          averagePower: 2200,
        ),
        screenOff: ScreenPowerStatsDto(
          duration: 3600,
          usedPercentage: 4,
          averagePower: 180,
        ),
        appEntries: [
          AppUsageEntryDto(
            packageName: 'com.example.browser',
            displayName: '示例浏览器',
            report: BatteryStatsReportDto(
              duration: 1800,
              percentageDifference: -8,
              averagePower: 1950,
              maxPower: 3100,
              averageTemperature: 35,
              maxTemperature: 38,
              percentageDataPoints: [
                ChartPointDto(x: 0, y: 92),
                ChartPointDto(x: 1, y: 84),
              ],
              powerDataPoints: [
                ChartPointDto(x: 0, y: 1.8),
                ChartPointDto(x: 1, y: 2.1),
              ],
              temperatureDataPoints: [
                ChartPointDto(x: 0, y: 34),
                ChartPointDto(x: 1, y: 36),
              ],
            ),
          ),
        ],
      );

  @override
  Future<ChargingAnalysisDto> getChargingAnalysis() async =>
      ChargingAnalysisDto(
        chargingStats: BatteryStatsReportDto(
          duration: 2400,
          percentageDifference: 50,
          averagePower: 18500,
          maxPower: 32000,
          averageTemperature: 36,
          maxTemperature: 39,
          percentageDataPoints: [
            ChartPointDto(x: 0, y: 30),
            ChartPointDto(x: 1, y: 80),
          ],
          powerDataPoints: [
            ChartPointDto(x: 0, y: 28),
            ChartPointDto(x: 1, y: 12),
          ],
          temperatureDataPoints: [
            ChartPointDto(x: 0, y: 33),
            ChartPointDto(x: 1, y: 38),
          ],
        ),
        batteryHealth: BatteryHealthDto(
          sampleSize: 14,
          totalChargedPercentage: 850,
          totalChargedCapacity: 157850,
          estimatingCapacity: 18557,
          device: DeviceInfoDto(
            capacityMah: 5000,
            healthText: '良好',
            technology: 'Li-poly',
            cycles: 82,
          ),
          asOf: '2026-12-01 12:00',
        ),
      );

  @override
  Future<HistoryPageResultDto> getHistoryPage({
    required int offset,
    required int limit,
    required bool forceRefresh,
  }) async {
    if (failingHistoryOffsets.remove(offset)) {
      throw StateError('Injected history read failure');
    }
    final visible = _allRows.where((r) {
      if (hideWireless && r.chargeSource == ChargeSourceDto.wireless) {
        return false;
      }
      return true;
    }).toList();
    final items = visible.skip(offset).take(historyPageSize ?? limit).toList();
    final nextOffset = offset + items.length;
    return HistoryPageResultDto(
      loadStatus: HistoryLoadStatusDto.ready,
      refreshStatus: HistoryRefreshStatusDto.fresh,
      filterTier: tier,
      hideWirelessCharging: hideWireless,
      isFilteringActive: tier != HistoryFilterTierDto.off || hideWireless,
      totalCount: _allRows.length,
      hiddenCount: _allRows.length - visible.length,
      hasMore: nextOffset < visible.length,
      nextOffset: nextOffset < visible.length ? nextOffset : null,
      items: items,
    );
  }

  @override
  Future<void> setHistoryFilter({
    required HistoryFilterTierDto tier,
    required bool hideWirelessCharging,
  }) async {
    this.tier = tier;
    hideWireless = hideWirelessCharging;
  }

  @override
  Future<bool> deleteHistorySessions(List<DeletedSessionKeyDto> keys) async {
    lastDeleted = keys;
    return true;
  }

  @override
  Future<HistoryDetailDto> getHistoryDetail({
    required SessionRefDto ref,
    required double plotWidthDp,
    required bool forceRefresh,
  }) async {
    lastPlotWidthDp = plotWidthDp;
    return HistoryDetailDto(
      status: HistoryDetailStatusDto.ready,
      readFailed: false,
      ref: ref,
      headline: '放电记录详情',
      dateRange: '今天 10:00 - 11:00',
      firstPercentage: 92,
      lastPercentage: 78,
      duration: 3600,
      chart: HistoryBatteryChartDto(
        start: 0,
        end: 100,
        usesUtcTime: false,
        durationSeconds: 3600,
        contextRuns: [
          HistorySampleRunDto(
            points: [
              HistorySampleDto(chartTime: 0, percentage: 95),
              HistorySampleDto(chartTime: 15, percentage: 93),
            ],
          ),
        ],
        selectedSegments: [
          HistoryChartSegmentDto(
            network: HistoryNetworkDto.wlan,
            points: [
              HistorySampleDto(chartTime: 0, percentage: 92),
              HistorySampleDto(chartTime: 50, percentage: 85),
              HistorySampleDto(chartTime: 100, percentage: 78),
            ],
          ),
        ],
        isolatedPoints: const [],
        endpoints: [
          HistoryChartMarkerDto(
            network: HistoryNetworkDto.wlan,
            point: HistorySampleDto(chartTime: 0, percentage: 92),
          ),
          HistoryChartMarkerDto(
            network: HistoryNetworkDto.wlan,
            point: HistorySampleDto(chartTime: 100, percentage: 78),
          ),
        ],
        networks: const [HistoryNetworkDto.wlan],
        ticks: [
          HistoryChartTickDto(position: 0, label: '10:00'),
          HistoryChartTickDto(position: 100, label: '11:00'),
        ],
      ),
      chartFailed: false,
      statsFailed: false,
      continuousCharging: false,
      chargingAnalysis: ref.kind == SessionKindDto.charging
          ? await getChargingAnalysis()
          : null,
      powerAnalysis: ref.kind == SessionKindDto.discharging
          ? await getPowerConsumptionAnalysis()
          : null,
    );
  }

  @override
  Future<AppSettingsDto> getSettings() async => AppSettingsDto(
    preciseCurrent: preciseCurrent,
    floatMonitorRunning: false,
    accessibilityEnabled: true,
    currentAdjusted: true,
    liquidGlassMode: 'ultra',
    themeMode: 'system',
    versionName: '2.0.0',
    versionCode: 200000,
  );

  @override
  Future<void> setPreciseCurrent(bool enabled) async {
    preciseCurrent = enabled;
  }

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
  Future<void> exitAppExcludeFromRecents() async {}
  @override
  Future<Map<String, String>> resolveAppIconPaths(
    List<String> packageNames,
  ) async => const {};

  @override
  void dispose() {
    unawaited(_historyUpdatesController.close());
  }
}

void main() {
  test('app usage estimate requires measured power and a nonzero window', () {
    expect(appUsagePercentText(null), '暂无有效数据');
    expect(appUsagePercentText(0.5), '<1%');
    expect(appUsagePercentText(5.0), '5%');
  });

  testWidgets('history retries failed reads and can load the next page manually',
      (tester) async {
    final repository = _M2FakeRepository()
      ..historyPageSize = 1
      ..failingHistoryOffsets.addAll([0, 1]);
    addTearDown(repository.dispose);
    await tester.pumpWidget(AltocumulusApp(repository: repository));
    await tester.pumpAndSettle();
    await tester.tap(find.text('历史'));
    await tester.pumpAndSettle();

    expect(find.text('历史记录读取失败'), findsOneWidget);
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(find.text('屏幕放电'), findsOneWidget);
    expect(find.text('无线充电'), findsNothing);

    await tester.tap(find.text('加载更多'));
    await tester.pumpAndSettle();
    expect(find.text('加载更多失败'), findsOneWidget);
    expect(find.text('屏幕放电'), findsOneWidget);
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(find.text('无线充电'), findsOneWidget);
  });

  testWidgets(
    'Overview navigates to Power & Charging analysis and expands MultiLineChart',
    (tester) async {
      tester.view
        ..physicalSize = const Size(360, 800)
        ..devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final repo = _M2FakeRepository();
      addTearDown(repo.dispose);

      await tester.pumpWidget(AltocumulusApp(repository: repo));
      await tester.pumpAndSettle();

      await tester.tap(find.text('耗电分析'));
      await tester.pumpAndSettle();
      expect(find.text('示例浏览器'), findsOneWidget);
      expect(find.text('2.20 W'), findsOneWidget);
      expect(find.text('0.18 W'), findsOneWidget);
      expect(find.text('1.95 W · 35°C'), findsOneWidget);

      final appRow = tester.widget<prism.DecorationListItem>(
        find.ancestor(
          of: find.text('示例浏览器'),
          matching: find.byType(prism.DecorationListItem),
        ),
      );
      expect(appRow.leading, isNotNull);
      final appIcon = find.descendant(
        of: find.byWidget(appRow.leading!),
        matching: find.byType(Image),
      );
      expect(tester.getSize(appIcon), const Size.square(40));
      expect(tester.widget<Image>(appIcon).fit, BoxFit.contain);
      expect(
        find.descendant(
          of: find.byWidget(appRow.leading!),
          matching: find.byType(ClipRSuperellipse),
        ),
        findsNothing,
      );

      await tester.tap(find.text('示例浏览器'));
      await tester.pumpAndSettle();
      expect(find.byType(MultiLineChart), findsOneWidget);
      final maxPower = find.text('最高功耗 3.10 W');
      final averagePower = find.text('平均功耗 1.95 W');
      final maxTemperature = find.text('最高温度 38 °C');
      final averageTemperature = find.text('平均温度 35 °C');
      expect(
        tester.getTopLeft(maxPower).dx,
        tester.getTopLeft(maxTemperature).dx,
      );
      expect(
        tester.getTopLeft(averagePower).dx,
        tester.getTopLeft(averageTemperature).dx,
      );
      expect(
        tester.getTopLeft(maxPower).dy,
        tester.getTopLeft(averagePower).dy,
      );

      expect(tester.getSize(find.byTooltip('返回')), const Size.square(44));
      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();

      await tester.tap(find.text('设置'));
      await tester.pumpAndSettle();
      final preciseSwitch = find.byWidgetPredicate(
        (widget) => widget is prism.Switch && widget.semanticLabel == '精准电流显示',
      );
      await tester.tap(preciseSwitch);
      await tester.pumpAndSettle();
      expect(repo.preciseCurrent, isTrue);
      await tester.tap(find.text('概览'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('耗电分析'));
      await tester.pumpAndSettle();
      expect(find.text('2200 mW'), findsOneWidget);
      expect(find.text('1950 mW · 35°C'), findsOneWidget);
      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();

      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
      await tester.pumpAndSettle();
      expect(find.text('充电分析'), findsNothing);
      repo.batteryStatus = 2;
      await tester.pump(const Duration(seconds: 2));
      await tester.pumpAndSettle();
      expect(find.text('正在统计本次充电数据'), findsOneWidget);
      expect(find.text('耗电分析'), findsNothing);
      await tester.tap(find.text('充电分析'));
      await tester.pumpAndSettle();
      expect(find.text('电池充电曲线'), findsOneWidget);
      expect(find.text('32000 mW'), findsOneWidget);
      expect(find.text('18500 mW'), findsOneWidget);
      await tester.scrollUntilVisible(
        find.text('电池健康估计'),
        250,
        scrollable: find.byType(Scrollable).last,
      );
      expect(find.text('功率/温度变化曲线'), findsOneWidget);
      expect(find.text('电池健康估计'), findsOneWidget);
      expect(find.text('4820 mAh'), findsOneWidget);
      expect(find.text('96.4%'), findsOneWidget);
    },
  );

  testWidgets(
    'History tab supports detail push with plotWidthDp and long-press delete confirmation',
    (tester) async {
      final repo = _M2FakeRepository();
      addTearDown(repo.dispose);

      await tester.pumpWidget(AltocumulusApp(repository: repo));
      await tester.pumpAndSettle();

      await tester.tap(find.text('历史'));
      await tester.pumpAndSettle();
      expect(find.text('屏幕放电'), findsOneWidget);
      expect(find.text('无线充电'), findsOneWidget);

      // Push both detail types and verify the shared power formatting.
      await tester.tap(find.text('屏幕放电'));
      await tester.pumpAndSettle();
      expect(repo.lastPlotWidthDp, isNotNull);
      expect(repo.lastPlotWidthDp!, greaterThan(200));
      expect(find.byType(HistoryBatteryChart), findsOneWidget);
      final detailHeadline = tester.widget<Text>(find.text('放电记录详情'));
      expect(detailHeadline.style?.fontSize, prism.AppTextStyle.title1.size);
      final chartLeft = tester.getTopLeft(find.text('使用时长').first).dx;
      for (final label in ['放电记录详情', '今天 10:00 - 11:00']) {
        expect(
          tester.getTopLeft(find.text(label)).dx,
          closeTo(chartLeft, 0.01),
        );
      }
      expect(
        tester.getTopLeft(find.byType(prism.Card).first).dx,
        lessThan(chartLeft),
      );
      await tester.scrollUntilVisible(
        find.text('2.20 W'),
        160,
        scrollable: find.byType(Scrollable),
      );
      expect(find.text('0.18 W'), findsOneWidget);
      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();

      await tester.tap(find.text('无线充电'));
      await tester.pumpAndSettle();
      await tester.scrollUntilVisible(
        find.text('32.00 W'),
        160,
        scrollable: find.byType(Scrollable),
      );
      expect(find.text('18.50 W'), findsOneWidget);
      await tester.scrollUntilVisible(
        find.textContaining('统计截止 2026-12-01 12:00'),
        200,
        scrollable: find.byType(Scrollable),
      );
      expect(find.textContaining('统计截止 2026-12-01 12:00'), findsOneWidget);

      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();

      // Long press to enter multi-select -> delete dialog -> confirms deletion.
      await tester.longPress(find.text('屏幕放电'));
      await tester.pumpAndSettle();
      expect(find.text('已选择 1 项'), findsOneWidget);

      final deleteButton = find.byTooltip('删除');
      await tester.tap(deleteButton);
      await tester.pumpAndSettle();
      expect(find.text('确认删除选中的 1 条记录？'), findsOneWidget);

      await tester.tap(find.text('删除'));
      await tester.pumpAndSettle();
      expect(repo.lastDeleted.length, 1);
      expect(repo.lastDeleted.first.digest, 'd1');
    },
  );

  testWidgets('History controls keep their geometry through selection motion', (
    tester,
  ) async {
    tester.view
      ..physicalSize = const Size(360, 800)
      ..devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final repo = _M2FakeRepository();
    addTearDown(repo.dispose);
    await tester.pumpWidget(AltocumulusApp(repository: repo));
    await tester.pumpAndSettle();
    await tester.tap(find.text('历史'));
    await tester.pumpAndSettle();

    final bar = find.byType(prism.AppBar);
    final filter = find.byTooltip('筛选');
    final filterRenderBefore = tester.renderObject(filter);
    final barTitleFinder = find.descendant(of: bar, matching: find.text('历史'));
    final historyTitleBefore = tester.getRect(barTitleFinder);
    expect(find.byType(prism.FloatingHeader), findsOneWidget);
    expect(tester.getSize(bar).height, 72);
    final filterRect = tester.getRect(filter);
    expect(filterRect.size, const Size.square(44));
    expect(tester.getRect(bar).right - filterRect.right, 16);
    final dayTitle = find.text('今天');
    expect(
      tester.getRect(dayTitle).top - tester.getRect(bar).bottom,
      greaterThanOrEqualTo(12),
    );

    final rowTitle = find.text('屏幕放电');
    final card = find.ancestor(of: rowTitle, matching: find.byType(prism.Card));
    final before = tester.getRect(card);
    final timeRange = tester.widget<Text>(
      find.text('11月30日 23:35 - 12月1日 06:40'),
    );
    expect(timeRange.maxLines, isNull);
    expect(timeRange.overflow, isNot(TextOverflow.ellipsis));

    await tester.longPress(rowTitle);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    final during = tester.getRect(card);
    expect(during.width, inExclusiveRange(before.width - 36, before.width));
    expect(during.left, closeTo(before.left, 0.01));
    await tester.pumpAndSettle();
    expect(identical(tester.renderObject(filter), filterRenderBefore), isTrue);
    expect(
      tester.getSemantics(card).getSemanticsData().flagsCollection.isChecked,
      CheckedState.isTrue,
    );
    expect(
      find.ancestor(
        of: find.text('全选'),
        matching: find.byType(prism.ListHeader),
      ),
      findsOneWidget,
    );
    expect(
      tester.getRect(dayTitle).top,
      greaterThan(tester.getRect(bar).bottom),
    );
    final dayButton = find.ancestor(
      of: find.text('全选'),
      matching: find.byType(prism.PressSurface),
    );
    final dayControl = tester.widget<prism.PressSurface>(dayButton);
    expect(dayControl.tapTarget.height, 40);
    final labelHeight = tester.getSize(find.text('全选')).height;
    expect(labelHeight + dayControl.padding.vertical, lessThanOrEqualTo(24));
    await tester.tap(find.text('全选'));
    await tester.pumpAndSettle();
    expect(find.text('已选择 2 项'), findsOneWidget);
    await tester.tap(find.text('取消全选'));
    await tester.pumpAndSettle();
    expect(find.text('已选择 0 项'), findsOneWidget);
    final group = tester.widget<prism.TonalButtonGroup>(
      find.byType(prism.TonalButtonGroup),
    );
    expect(group.children, hasLength(2));
    expect(
      group.children.cast<prism.AppBarActionButton>().every(
        (button) => button.data.isSelected != true,
      ),
      isTrue,
    );
    expect(tester.getRect(filter), filterRect);
    expect(tester.getSize(find.byTooltip('取消选择')), const Size.square(44));

    await tester.tap(find.byTooltip('取消选择'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 80));
    expect(tester.getRect(card).width, lessThan(before.width));
    await tester.pumpAndSettle();
    expect(
      tester.getRect(barTitleFinder).left,
      closeTo(historyTitleBefore.left, 0.01),
    );
    expect(identical(tester.renderObject(filter), filterRenderBefore), isTrue);
    await tester.longPress(rowTitle);
    await tester.pumpAndSettle();
    expect(find.text('已选择 1 项'), findsOneWidget);
    expect(tester.getRect(card).width, closeTo(before.width - 36, 0.01));
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'Offstage History tab does not leak filter BarItemPresence onto pushed CardPageRoute',
    (tester) async {
      final repo = _M2FakeRepository();
      addTearDown(repo.dispose);

      await tester.pumpWidget(AltocumulusApp(repository: repo));
      await tester.pumpAndSettle();

      // Overview tab is active and History tab is offstage; pushing Power or
      // Charging must not lift HistoryPage's filter button into rootOverlay.
      await tester.tap(find.text('耗电分析'));
      await tester.pumpAndSettle();
      expect(find.text('示例浏览器'), findsOneWidget);

      final appRow = tester.widget<prism.DecorationListItem>(
        find.ancestor(
          of: find.text('示例浏览器'),
          matching: find.byType(prism.DecorationListItem),
        ),
      );
      expect(appRow.leading, isNotNull);
      final appIcon = find.descendant(
        of: find.byWidget(appRow.leading!),
        matching: find.byType(Image),
      );
      expect(tester.getSize(appIcon), const Size.square(40));
      expect(tester.widget<Image>(appIcon).fit, BoxFit.contain);
      expect(
        find.descendant(
          of: find.byWidget(appRow.leading!),
          matching: find.byType(ClipRSuperellipse),
        ),
        findsNothing,
      );
      expect(find.byTooltip('筛选'), findsNothing);

      await tester.tap(find.byTooltip('返回'));
      await tester.pumpAndSettle();

      // Switching to History tab activates its BarItemPresence normally.
      await tester.tap(find.text('历史'));
      await tester.pumpAndSettle();
      expect(find.byTooltip('筛选'), findsOneWidget);

      await tester.tap(find.byTooltip('筛选'));
      await tester.pumpAndSettle();
      expect(find.text('隐藏无线充电记录'), findsOneWidget);
    },
  );
}
