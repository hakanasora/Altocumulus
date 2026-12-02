import 'package:altocumulus/app/app_theme.dart';
import 'package:altocumulus/bridge/altocumulus_repository.dart';
import 'package:altocumulus/ui/charts/cumulus_charts.dart';
import 'package:altocumulus/ui/formatters.dart';
import 'package:altocumulus/views/overview/overview_page.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart';

class _OverviewRepository extends Fake implements AltocumulusRepository {
  int batteryStatus = batteryStatusDischarging;
  ActiveChargingSummaryDto? activeCharging;

  @override
  Future<LiveBatterySnapshotDto> getLiveBatterySnapshot() async =>
      LiveBatterySnapshotDto(
        serviceCreated: true,
        currentAdjusted: true,
        preciseCurrent: true,
        currentUnitUA: false,
        capacity: 82,
        current: 500,
        power: 2100,
        temperature: 33,
        batteryStatus: batteryStatus,
      );

  @override
  Future<HomeSummaryDto> getHomeSummary({
    required bool includeUsageReport,
    required bool includeChargingSummary,
    required bool include24hChartOnly,
  }) async => HomeSummaryDto(
    snapshot: await getLiveBatterySnapshot(),
    usedPercentage: 18,
    screenOnDuration: 3600,
    remainingUsageTime: 18000,
    percentageDataPoints: [
      ChartPointDto(x: 0, y: 100),
      ChartPointDto(x: 1, y: 82),
    ],
    activeCharging: activeCharging,
  );
}

void main() {
  testWidgets('one overview card follows the live charging state', (
    tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(360, 740);
    tester.platformDispatcher.textScaleFactorTestValue = 1.2;
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);

    final repository = _OverviewRepository();
    var powerOpens = 0;
    var chargingOpens = 0;
    await tester.pumpWidget(
      PrismApp(
        theme: buildAppTheme(Brightness.light),
        home: ViewScope(
          size: const Size(360, 740),
          isMobile: true,
          child: OverviewPage(
            repository: repository,
            onOpenPowerAnalysis: () => powerOpens++,
            onOpenChargingAnalysis: () => chargingOpens++,
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    final title = find.widgetWithText(AppBar, 'Altocumulus');
    final brand = find.descendant(of: title, matching: find.byType(Image));
    expect(tester.getSize(brand), const Size.square(34));

    final sessionCard = find.ancestor(
      of: find.byType(SingleLineChart),
      matching: find.byType(Card),
    );
    final powerEntry = find.descendant(
      of: sessionCard,
      matching: find.text('耗电分析'),
    );
    final chargingEntry = find.descendant(
      of: sessionCard,
      matching: find.text('充电分析'),
    );
    expect(sessionCard, findsOneWidget);
    expect(powerEntry, findsOneWidget);
    expect(chargingEntry, findsNothing);
    await tester.tap(powerEntry);
    expect(powerOpens, 1);

    for (final status in [batteryStatusCharging, batteryStatusFull]) {
      repository.batteryStatus = status;
      await tester.pump(const Duration(seconds: 1));
      await tester.pumpAndSettle();
      expect(powerEntry, findsNothing);
      expect(chargingEntry, findsOneWidget);
      expect(find.text('正在统计本次充电数据'), findsOneWidget);
      expect(find.text('已消耗电量'), findsNothing);
    }
    await tester.tap(chargingEntry);
    expect(chargingOpens, 1);

    repository.batteryStatus = batteryStatusCharging;
    repository.activeCharging = ActiveChargingSummaryDto(
      chargedPercentage: 12,
      duration: 1800,
      averagePower: 9150,
    );
    await tester.pump(const Duration(seconds: 1));
    await tester.pumpAndSettle();
    expect(chargingEntry, findsOneWidget);
    expect(find.text('正在统计本次充电数据'), findsNothing);
    expect(find.text('已充入电量'), findsOneWidget);
    expect(find.text('充电时长'), findsOneWidget);
    expect(find.text('平均充入功率'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
