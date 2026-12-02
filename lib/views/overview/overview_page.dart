import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/charts/cumulus_charts.dart';
import '../../ui/formatters.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/active_polling.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';

class OverviewPage extends StatefulWidget {
  const OverviewPage({
    super.key,
    required this.repository,
    this.onOpenPowerAnalysis,
    this.onOpenChargingAnalysis,
    this.onOpenCurrentAdjust,
  });

  final AltocumulusRepository repository;
  final VoidCallback? onOpenPowerAnalysis;
  final VoidCallback? onOpenChargingAnalysis;
  final VoidCallback? onOpenCurrentAdjust;

  @override
  State<OverviewPage> createState() => _OverviewPageState();
}

class _OverviewPageState extends State<OverviewPage>
    with
        WidgetsBindingObserver,
        ActivePollingMixin<OverviewPage>,
        RouteMotionHoldMixin<OverviewPage> {
  final ValueNotifier<LiveBatterySnapshotDto?> _liveNotifier = ValueNotifier(
    null,
  );
  final ValueNotifier<(bool, bool)> _flagsNotifier = ValueNotifier((
    true,
    true,
  ));
  final ValueNotifier<bool> _refreshingNotifier = ValueNotifier(false);
  HomeSummaryDto? _summary;
  String? _errorMessage;
  int _summaryCountdown = 0;

  @override
  Duration get pollInterval => const Duration(seconds: 1);

  @override
  void initState() {
    super.initState();
    unawaited(_loadSummary(showSpinner: true));
  }

  @override
  void dispose() {
    _liveNotifier.dispose();
    _flagsNotifier.dispose();
    _refreshingNotifier.dispose();
    super.dispose();
  }

  @override
  void onPollTick() {
    unawaited(_pollLiveSnapshot());
    _summaryCountdown++;
    if (_summaryCountdown >= 15) {
      _summaryCountdown = 0;
      unawaited(_loadSummary(showSpinner: false));
    }
  }

  void _syncLiveSnapshot(LiveBatterySnapshotDto snapshot) {
    _liveNotifier.value = snapshot;
    final nextFlags = (snapshot.serviceCreated, snapshot.currentAdjusted);
    if (_flagsNotifier.value != nextFlags) {
      _flagsNotifier.value = nextFlags;
    }
  }

  Future<void> _pollLiveSnapshot() async {
    try {
      final snapshot = await widget.repository.getLiveBatterySnapshot();
      if (!mounted) {
        return;
      }
      final prevSummarySnapshot = _summary?.snapshot;
      final structuralChange =
          prevSummarySnapshot != null &&
          (snapshot.batteryStatus != prevSummarySnapshot.batteryStatus ||
              snapshot.preciseCurrent != prevSummarySnapshot.preciseCurrent);
      updateWhenRouteSettled(() {
        if (!mounted) {
          return;
        }
        _syncLiveSnapshot(snapshot);
        if (structuralChange) {
          unawaited(_loadSummary(showSpinner: false));
        }
      });
    } catch (_) {
      // Keep last known reading on transient poll errors.
    }
  }

  Future<void> _loadSummary({required bool showSpinner}) async {
    if (showSpinner && mounted) {
      _refreshingNotifier.value = true;
    }
    try {
      final knownCharging =
          _liveNotifier.value != null &&
          isChargingBatteryStatus(_liveNotifier.value!.batteryStatus);
      final summary = await widget.repository.getHomeSummary(
        includeUsageReport: !knownCharging,
        includeChargingSummary: true,
        include24hChartOnly: knownCharging,
      );
      if (!mounted) {
        return;
      }
      updateWhenRouteSettled(() {
        if (!mounted) {
          return;
        }
        _syncLiveSnapshot(summary.snapshot);
        setState(() {
          _summary = summary;
          _errorMessage = null;
        });
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      if (_summary == null) {
        setState(() {
          _errorMessage = '数据读取失败，请重试';
        });
      }
    } finally {
      if (mounted) {
        _refreshingNotifier.value = false;
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final horizontalInset = context.listInsets.margin;
    final topPadding = context.contentTopPadding;
    final bottomPadding = context.bottomInset + 20;

    return AppScaffold(
      title: const Text('Altocumulus'),
      showBackButton: false,
      loading: _refreshingNotifier,
      body: CustomScrollView(
        slivers: [
          SliverPadding(
            padding: EdgeInsets.fromLTRB(
              horizontalInset,
              topPadding,
              horizontalInset,
              bottomPadding,
            ),
            sliver: SliverList.list(
              children: [
                _HeroTelemetryCard(liveNotifier: _liveNotifier),
                ValueListenableBuilder<(bool, bool)>(
                  valueListenable: _flagsNotifier,
                  builder: (context, flags, _) => _StatusBanners(
                    serviceCreated: flags.$1,
                    currentAdjusted: flags.$2,
                    onOpenAccessibility:
                        widget.repository.openAccessibilitySettings,
                    onOpenCurrentAdjust: widget.onOpenCurrentAdjust,
                  ),
                ),
                const SizedBox(height: 12),
                if (_errorMessage != null && _summary == null)
                  SectionMessageCard(
                    title: _errorMessage!,
                    isWarning: true,
                    glyph: AppGlyphs.warning,
                    actionLabel: '重试',
                    onAction: () => unawaited(_loadSummary(showSpinner: true)),
                  )
                else if (_summary == null)
                  const Card(
                    inert: true,
                    padding: EdgeInsets.symmetric(vertical: 28),
                    child: Center(child: Text('正在加载统计数据…')),
                  )
                else ...[
                  _ChartSection(summary: _summary!),
                  const SizedBox(height: 12),
                  _SessionOverviewCard(
                    summary: _summary!,
                    onOpenPowerAnalysis: widget.onOpenPowerAnalysis,
                    onOpenChargingAnalysis: widget.onOpenChargingAnalysis,
                  ),
                  const SizedBox(height: 12),
                  _QuickAnalysisRow(
                    colorScheme: colorScheme,
                    onOpenPowerAnalysis: widget.onOpenPowerAnalysis,
                    onOpenChargingAnalysis: widget.onOpenChargingAnalysis,
                  ),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _HeroTelemetryCard extends StatelessWidget {
  const _HeroTelemetryCard({required this.liveNotifier});

  final ValueNotifier<LiveBatterySnapshotDto?> liveNotifier;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Card(
      inert: true,
      padding: const EdgeInsets.all(18),
      child: RepaintBoundary(
        child: ValueListenableBuilder<LiveBatterySnapshotDto?>(
          valueListenable: liveNotifier,
          builder: (context, data, _) {
            if (data == null) {
              return const Text('正在读取电池实时状态…');
            }
            final charging = isChargingBatteryStatus(data.batteryStatus);
            final statusBg = charging
                ? AppSemanticColors.chargingBadgeBg(colorScheme)
                : AppSemanticColors.dischargingBadgeBg(colorScheme);
            final statusFg = charging
                ? AppSemanticColors.chargingBadgeFg(colorScheme)
                : AppSemanticColors.dischargingBadgeFg(colorScheme);

            return Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    Text(
                      '${data.capacity}%',
                      style: AppTextStyle.title1
                          .of(context, emphasized: true)
                          .copyWith(
                            color: AppSemanticColors.accentBlue(colorScheme),
                            fontFeatures: const [FontFeature.tabularFigures()],
                          ),
                    ),
                    const SizedBox(width: 10),
                    DecoratedBox(
                      decoration: BoxDecoration(
                        color: statusBg,
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 10,
                          vertical: 4,
                        ),
                        child: Text(
                          batteryStatusLabel(data.batteryStatus),
                          style: AppTextStyle.caption1
                              .of(context, emphasized: true)
                              .copyWith(color: statusFg),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 16),
                Row(
                  children: [
                    _TelemetryCell(
                      label: '实时功率',
                      value: formatPower(
                        data.power,
                        preciseCurrent: data.preciseCurrent,
                      ),
                    ),
                    _TelemetryCell(
                      label: '实时电流',
                      value: formatCurrent(
                        data.current,
                        preciseCurrent: data.preciseCurrent,
                      ),
                    ),
                    _TelemetryCell(
                      label: '电池温度',
                      value: '${data.temperature}°C',
                    ),
                  ],
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}

class _StatusBanners extends StatelessWidget {
  const _StatusBanners({
    required this.serviceCreated,
    required this.currentAdjusted,
    required this.onOpenAccessibility,
    this.onOpenCurrentAdjust,
  });

  final bool serviceCreated;
  final bool currentAdjusted;
  final Future<void> Function() onOpenAccessibility;
  final VoidCallback? onOpenCurrentAdjust;

  @override
  Widget build(BuildContext context) {
    if (serviceCreated && currentAdjusted) {
      return const SizedBox.shrink();
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (!serviceCreated) ...[
          const SizedBox(height: 10),
          SectionMessageCard(
            title: '后台记录服务未运行',
            subtitle: '请开启无障碍服务以持续记录应用耗电与充放电历史',
            glyph: AppGlyphs.warning,
            isWarning: true,
            actionLabel: '去开启',
            onAction: () => unawaited(onOpenAccessibility()),
          ),
        ],
        if (!currentAdjusted) ...[
          const SizedBox(height: 10),
          SectionMessageCard(
            title: '建议完成电流校准',
            subtitle: '不同设备电流单位（mA/uA）与充放电符号可能不同',
            glyph: AppGlyphs.tune,
            isWarning: false,
            actionLabel: onOpenCurrentAdjust == null ? null : '去校准',
            onAction: onOpenCurrentAdjust,
          ),
        ],
      ],
    );
  }
}

class _TelemetryCell extends StatelessWidget {
  const _TelemetryCell({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Expanded(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label,
            style: AppTextStyle.caption1
                .of(context)
                .copyWith(color: colorScheme.onSurfaceVariant),
          ),
          const SizedBox(height: 4),
          Text(
            value,
            style: AppTextStyle.subheadline
                .of(context, emphasized: true)
                .copyWith(
                  color: colorScheme.onSurface,
                  fontFeatures: const [FontFeature.tabularFigures()],
                ),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
        ],
      ),
    );
  }
}

class _ChartSection extends StatelessWidget {
  const _ChartSection({required this.summary});

  final HomeSummaryDto summary;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Card(
      inert: true,
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            '最近 24 小时电量变化',
            style: AppTextStyle.subheadline
                .of(context, emphasized: true)
                .copyWith(color: colorScheme.primary),
          ),
          const SizedBox(height: 12),
          if (summary.percentageDataPoints.length < 2)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 28),
              child: Center(
                child: Text(
                  '暂无足够 24 小时采样数据',
                  style: AppTextStyle.body
                      .of(context)
                      .copyWith(color: colorScheme.onSurfaceVariant),
                ),
              ),
            )
          else
            SingleLineChart(
              points: summary.percentageDataPoints,
              lineColor: AppSemanticColors.accentBlue(colorScheme),
              yAxisMaxValue: 100,
              height: 150,
            ),
        ],
      ),
    );
  }
}

class _SessionOverviewCard extends StatelessWidget {
  const _SessionOverviewCard({
    required this.summary,
    this.onOpenPowerAnalysis,
    this.onOpenChargingAnalysis,
  });

  final HomeSummaryDto summary;
  final VoidCallback? onOpenPowerAnalysis;
  final VoidCallback? onOpenChargingAnalysis;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final snapshot = summary.snapshot;
    final charging = isChargingBatteryStatus(snapshot.batteryStatus);
    final active = summary.activeCharging;

    if (charging && active != null) {
      return Card(
        onPressed: onOpenChargingAnalysis,
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                GlyphIcon(
                  AppGlyphs.bolt,
                  size: 18,
                  color: AppSemanticColors.cellularGreen(colorScheme),
                ),
                const SizedBox(width: 8),
                Text(
                  '正在充电',
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(color: colorScheme.primary),
                ),
                const Spacer(),
                Text(
                  '查看充电分析',
                  style: AppTextStyle.caption1
                      .of(context, emphasized: true)
                      .copyWith(color: AppSemanticColors.accentBlue(colorScheme)),
                ),
              ],
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                _TelemetryCell(
                  label: '已充入电量',
                  value: '${active.chargedPercentage}%',
                ),
                _TelemetryCell(
                  label: '已充入时长',
                  value: formatDuration(active.duration),
                ),
                _TelemetryCell(
                  label: '平均充入功率',
                  value: formatPower(
                    active.averagePower,
                    preciseCurrent: snapshot.preciseCurrent,
                  ),
                ),
              ],
            ),
          ],
        ),
      );
    }

    return Card(
      onPressed: onOpenPowerAnalysis,
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              GlyphIcon(
                AppGlyphs.consumption,
                size: 18,
                color: AppSemanticColors.accentBlue(colorScheme),
              ),
              const SizedBox(width: 8),
              Text(
                '当前放电概况',
                style: AppTextStyle.subheadline
                    .of(context, emphasized: true)
                    .copyWith(color: colorScheme.primary),
              ),
              const Spacer(),
              Text(
                '查看耗电分析',
                style: AppTextStyle.caption1
                    .of(context, emphasized: true)
                    .copyWith(color: AppSemanticColors.accentBlue(colorScheme)),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              _TelemetryCell(
                label: '已消耗电量',
                value: '${summary.usedPercentage}%',
              ),
              _TelemetryCell(
                label: '亮屏时长',
                value: formatDuration(summary.screenOnDuration),
              ),
              _TelemetryCell(
                label: '预计可用',
                value: summary.remainingUsageTime > 0
                    ? formatDuration(summary.remainingUsageTime)
                    : '计算中',
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _QuickAnalysisRow extends StatelessWidget {
  const _QuickAnalysisRow({
    required this.colorScheme,
    this.onOpenPowerAnalysis,
    this.onOpenChargingAnalysis,
  });

  final ColorScheme colorScheme;
  final VoidCallback? onOpenPowerAnalysis;
  final VoidCallback? onOpenChargingAnalysis;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Expanded(
          child: Card(
            onPressed: onOpenPowerAnalysis,
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
            child: Row(
              children: [
                GlyphIcon(
                  AppGlyphs.consumption,
                  size: 18,
                  color: AppSemanticColors.accentBlue(colorScheme),
                ),
                const SizedBox(width: 10),
                Text(
                  '耗电分析',
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(color: colorScheme.onSurface),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: Card(
            onPressed: onOpenChargingAnalysis,
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
            child: Row(
              children: [
                GlyphIcon(
                  AppGlyphs.bolt,
                  size: 18,
                  color: AppSemanticColors.cellularGreen(colorScheme),
                ),
                const SizedBox(width: 10),
                Text(
                  '充电分析',
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(color: colorScheme.onSurface),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
