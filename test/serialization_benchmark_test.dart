import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:altocumulus/bridge/generated/altocumulus_api.g.dart';

void main() {
  test('Pigeon codec worst-case 30d payload roundtrip stays fast and compact', () {
    const codec = AltocumulusHostApi.pigeonChannelCodec;

    final pts500 = List.generate(
      500,
      (i) => ChartPointDto(x: i * 10.0, y: (i % 100).toDouble()),
    );
    final powerDto = PowerConsumptionAnalysisDto(
      screenOn: ScreenPowerStatsDto(
        duration: 36000,
        usedPercentage: 65,
        averagePower: 1450,
      ),
      screenOff: ScreenPowerStatsDto(
        duration: 180000,
        usedPercentage: 35,
        averagePower: 120,
      ),
      appEntries: List.generate(
        40,
        (i) => AppUsageEntryDto(
          packageName: 'com.example.app$i',
          displayName: '示例应用 $i',
          iconPath: '/data/user/0/altocumulus.battery.stats/cache/package_icons/com.example.app$i/12345.webp',
          report: BatteryStatsReportDto(
            duration: 3600,
            percentageDifference: -5,
            averagePower: 1200,
            maxPower: 3500,
            averageTemperature: 36,
            maxTemperature: 41,
            percentageDataPoints: const [],
            powerDataPoints: pts500,
            temperatureDataPoints: pts500,
          ),
        ),
      ),
    );

    final swPower = Stopwatch()..start();
    final ByteData? encodedPower = codec.encodeMessage(powerDto);
    final decodedPower = codec.decodeMessage(encodedPower) as PowerConsumptionAnalysisDto;
    swPower.stop();

    final historyDto = HistoryPageResultDto(
      loadStatus: HistoryLoadStatusDto.ready,
      refreshStatus: HistoryRefreshStatusDto.fresh,
      filterTier: HistoryFilterTierDto.standard,
      hideWirelessCharging: false,
      isFilteringActive: true,
      totalCount: 900,
      hiddenCount: 45,
      hasMore: true,
      nextOffset: 120,
      items: List.generate(
        120,
        (i) => HistorySessionRowDto(
          ref: SessionRefDto(
            kind: i.isEven ? SessionKindDto.discharging : SessionKindDto.charging,
            firstTimestamp: 1700000000 + i * 3600,
            lastTimestamp: 1700003000 + i * 3600,
            sampleCount: 1500,
            digest: 'a' * 64,
            startBoundary: SessionBoundaryDto.stateChange,
            endBoundary: SessionBoundaryDto.stateChange,
          ),
          key: DeletedSessionKeyDto(
            kind: i.isEven ? SessionKindDto.discharging : SessionKindDto.charging,
            firstTimestamp: 1700000000 + i * 3600,
            lastTimestamp: 1700003000 + i * 3600,
            digest: 'a' * 64,
          ),
          dayLabel: '今天',
          title: '使用 12%',
          timeRange: '08:00 ~ 11:30',
          durationText: '3小时30分钟',
          duration: 12600,
          firstPercentage: 92,
          lastPercentage: 80,
          chargeSource: ChargeSourceDto.wired,
          usesUtcTime: true,
          isShortZeroChange: false,
        ),
      ),
    );

    final swHistory = Stopwatch()..start();
    final ByteData? encodedHistory = codec.encodeMessage(historyDto);
    final decodedHistory = codec.decodeMessage(encodedHistory) as HistoryPageResultDto;
    swHistory.stop();

    final detailDto = HistoryDetailDto(
      status: HistoryDetailStatusDto.ready,
      readFailed: false,
      firstPercentage: 95,
      lastPercentage: 15,
      duration: 28800,
      chartFailed: false,
      statsFailed: false,
      continuousCharging: false,
      chart: HistoryBatteryChartDto(
        start: 0,
        end: 28800000,
        usesUtcTime: true,
        durationSeconds: 28800,
        contextRuns: [
          HistorySampleRunDto(
            points: List.generate(
              200,
              (i) => HistorySampleDto(chartTime: i * 100.0, percentage: 95),
            ),
          ),
        ],
        selectedSegments: [
          HistoryChartSegmentDto(
            network: HistoryNetworkDto.wlan,
            points: List.generate(
              722,
              (i) => HistorySampleDto(chartTime: i * 30000.0, percentage: 95 - (i ~/ 10)),
            ),
          ),
        ],
        isolatedPoints: const [],
        endpoints: const [],
        networks: const [HistoryNetworkDto.wlan],
        ticks: [
          HistoryChartTickDto(position: 0, label: '08:00'),
          HistoryChartTickDto(position: 14400000, label: '12:00'),
          HistoryChartTickDto(position: 28800000, label: '16:00'),
        ],
      ),
    );

    final swDetail = Stopwatch()..start();
    final ByteData? encodedDetail = codec.encodeMessage(detailDto);
    final decodedDetail = codec.decodeMessage(encodedDetail) as HistoryDetailDto;
    swDetail.stop();

    // ignore: avoid_print
    print(
      '[CODEC_BENCH] power40x1000pts=${swPower.elapsedMilliseconds}ms (${encodedPower?.lengthInBytes}B) '
      'history120rows=${swHistory.elapsedMilliseconds}ms (${encodedHistory?.lengthInBytes}B) '
      'detailChart=${swDetail.elapsedMilliseconds}ms (${encodedDetail?.lengthInBytes}B)',
    );

    expect(decodedPower.appEntries.length, 40);
    expect(decodedHistory.items.length, 120);
    expect(decodedDetail.chart!.contextRuns.first.points.length, 200);
    expect(decodedDetail.chart!.selectedSegments.first.points.length, 722);
    expect(swPower.elapsedMilliseconds, lessThan(200));
    expect(swHistory.elapsedMilliseconds, lessThan(100));
    expect(swDetail.elapsedMilliseconds, lessThan(100));
  });
}
