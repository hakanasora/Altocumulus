import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/charts/cumulus_charts.dart';
import '../../ui/formatters.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';

class HistoryDetailPage extends StatefulWidget {
  const HistoryDetailPage({
    super.key,
    required this.repository,
    required this.row,
  });

  final AltocumulusRepository repository;
  final HistorySessionRowDto row;

  @override
  State<HistoryDetailPage> createState() => _HistoryDetailPageState();
}

class _HistoryDetailPageState extends State<HistoryDetailPage> {
  final ValueNotifier<bool> _loadingNotifier = ValueNotifier<bool>(false);
  final Map<String, String> _resolvedIconPaths = <String, String>{};
  final Set<String> _resolvingPackages = <String>{};

  StreamSubscription<void>? _historyUpdatesSub;
  HistoryDetailDto? _detail;
  bool _loadFailed = false;
  double? _fetchedWidth;
  double? _scheduledWidth;
  int _requestSeq = 0;

  @override
  void initState() {
    super.initState();
    _historyUpdatesSub = widget.repository.historyUpdates.listen((_) {
      if (!mounted) {
        return;
      }
      final width = _fetchedWidth ?? _scheduledWidth;
      if (width != null && _detail?.status == HistoryDetailStatusDto.loading) {
        unawaited(_loadDetail(plotWidthDp: width, forceRefresh: false));
      }
    });
  }

  @override
  void dispose() {
    unawaited(_historyUpdatesSub?.cancel());
    _loadingNotifier.dispose();
    super.dispose();
  }

  void _scheduleWidthLoadIfNeeded(double plotWidthDp) {
    final baseline = _scheduledWidth ?? _fetchedWidth;
    if (baseline != null && (plotWidthDp - baseline).abs() <= 24) {
      return;
    }
    _scheduledWidth = plotWidthDp;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) {
        return;
      }
      final targetWidth = _scheduledWidth;
      if (targetWidth == null) {
        return;
      }
      if (_fetchedWidth != null && (targetWidth - _fetchedWidth!).abs() <= 24) {
        return;
      }
      unawaited(_loadDetail(plotWidthDp: targetWidth, forceRefresh: false));
    });
  }

  Future<void> _loadDetail({
    required double plotWidthDp,
    required bool forceRefresh,
  }) async {
    final seq = ++_requestSeq;
    _fetchedWidth = plotWidthDp;
    if (mounted) {
      _loadingNotifier.value = true;
    }
    try {
      final detail = await widget.repository.getHistoryDetail(
        ref: widget.row.ref,
        plotWidthDp: plotWidthDp,
        forceRefresh: forceRefresh,
      );
      if (!mounted || seq != _requestSeq) {
        return;
      }
      setState(() {
        _detail = detail;
        _loadFailed = false;
      });
      final entries = detail.powerAnalysis?.appEntries;
      if (entries != null && entries.isNotEmpty) {
        unawaited(_resolveAppIcons(entries));
      }
    } catch (_) {
      if (!mounted || seq != _requestSeq) {
        return;
      }
      setState(() {
        _loadFailed = true;
      });
    } finally {
      if (mounted && seq == _requestSeq) {
        _loadingNotifier.value = false;
      }
    }
  }

  Future<void> _resolveAppIcons(List<AppUsageEntryDto> entries) async {
    final missing = <String>[];
    for (final entry in entries) {
      final pkg = entry.packageName;
      if (pkg.isEmpty ||
          (entry.iconPath?.isNotEmpty ?? false) ||
          _resolvedIconPaths.containsKey(pkg) ||
          _resolvingPackages.contains(pkg)) {
        continue;
      }
      _resolvingPackages.add(pkg);
      missing.add(pkg);
    }
    if (missing.isEmpty) {
      return;
    }
    try {
      final resolved = await widget.repository.resolveAppIconPaths(missing);
      if (!mounted || resolved.isEmpty) {
        return;
      }
      setState(() {
        _resolvedIconPaths.addAll(resolved);
      });
    } catch (_) {
      // Fall back to default app icon asset in AppUsageTile when resolution fails.
    } finally {
      _resolvingPackages.removeAll(missing);
    }
  }

  @override
  Widget build(BuildContext context) {
    final row = widget.row;
    return AppScaffold(
      title: Text(row.ref.kind == SessionKindDto.charging ? '充电详情' : '放电详情'),
      loading: _loadingNotifier,
      body: LayoutBuilder(
        builder: (context, constraints) {
          final horizontalInset = context.listInsets.margin;
          final plotWidthDp = (constraints.maxWidth - 2 * horizontalInset - 32)
              .clamp(200.0, 900.0);
          _scheduleWidthLoadIfNeeded(plotWidthDp);

          final topPadding = context.contentTopPadding;
          final bottomPadding = context.bottomInset + 20;

          return CustomScrollView(
            slivers: [
              SliverPadding(
                padding: EdgeInsets.fromLTRB(
                  horizontalInset,
                  topPadding,
                  horizontalInset,
                  bottomPadding,
                ),
                sliver: _buildBodySliver(context, plotWidthDp),
              ),
            ],
          );
        },
      ),
    );
  }

  Widget _buildBodySliver(BuildContext context, double plotWidthDp) {
    final colorScheme = context.colorScheme;
    final detail = _detail;

    if (_loadFailed && detail == null) {
      return SliverToBoxAdapter(
        child: SectionMessageCard(
          title: '记录详情读取失败',
          isWarning: true,
          glyph: AppGlyphs.warning,
          actionLabel: '重试',
          onAction: () => unawaited(
            _loadDetail(plotWidthDp: plotWidthDp, forceRefresh: true),
          ),
        ),
      );
    }

    if (detail == null || detail.status == HistoryDetailStatusDto.loading) {
      return const SliverToBoxAdapter(
        child: Card(
          inert: true,
          padding: EdgeInsets.symmetric(vertical: 32),
          child: Center(child: Text('正在读取记录详情…')),
        ),
      );
    }

    if (detail.status == HistoryDetailStatusDto.unavailable) {
      return const SliverToBoxAdapter(
        child: SectionMessageCard(
          title: '记录详情已不可用',
          subtitle: '该充放电记录可能已被清理或合并',
          glyph: AppGlyphs.info,
        ),
      );
    }

    if (detail.status == HistoryDetailStatusDto.failed || detail.readFailed) {
      return SliverToBoxAdapter(
        child: SectionMessageCard(
          title: '记录详情读取失败',
          isWarning: true,
          glyph: AppGlyphs.warning,
          actionLabel: '重试',
          onAction: () => unawaited(
            _loadDetail(plotWidthDp: plotWidthDp, forceRefresh: true),
          ),
        ),
      );
    }

    final row = widget.row;
    final headline = detail.headline != null && detail.headline!.isNotEmpty
        ? detail.headline!
        : row.title;
    final dateRange = detail.dateRange != null && detail.dateRange!.isNotEmpty
        ? detail.dateRange!
        : row.timeRange;

    final items = <Widget>[
      _DetailSummaryCard(
        row: row,
        headline: headline,
        dateRange: dateRange,
        firstPercentage: detail.firstPercentage,
        lastPercentage: detail.lastPercentage,
        continuousCharging: detail.continuousCharging,
      ),
      const SizedBox(height: 12),
      _DetailChartCard(
        kind: row.ref.kind,
        sampleCount: row.ref.sampleCount,
        durationSeconds: detail.duration,
        chart: detail.chart,
        chartFailed: detail.chartFailed,
      ),
    ];

    if (detail.statsFailed) {
      items.addAll([
        const SizedBox(height: 12),
        SectionMessageCard(
          title: '部分统计数据读取失败',
          subtitle: '可尝试重新加载完整统计信息',
          glyph: AppGlyphs.warning,
          isWarning: true,
          actionLabel: '重试',
          onAction: () => unawaited(
            _loadDetail(plotWidthDp: plotWidthDp, forceRefresh: true),
          ),
        ),
      ]);
    }

    final chargingAnalysis = detail.chargingAnalysis;
    if (chargingAnalysis != null) {
      final stats = chargingAnalysis.chargingStats;
      final averagePower = stats.averagePower;
      final hasChargingCurves =
          stats.powerDataPoints.length >= 2 ||
          stats.temperatureDataPoints.length >= 2;
      items.addAll([
        const SizedBox(height: 12),
        if (stats.percentageDataPoints.isNotEmpty)
          ChargingStatsGrid(
            stats: stats,
            durationLabel: stats.duration == detail.duration
                ? '充电时长'
                : '已采样时长',
          )
        else
          const SectionMessageCard(
            title: '样本数量不足，无法统计充电数据',
            glyph: AppGlyphs.info,
          ),
        if (hasChargingCurves) ...[
          const SizedBox(height: 12),
          Card(
            inert: true,
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '功率/温度变化曲线',
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(color: colorScheme.primary),
                ),
                const SizedBox(height: 12),
                MultiLineChart(
                  series0: stats.powerDataPoints,
                  series1: stats.temperatureDataPoints,
                  average0: averagePower == null ? null : averagePower / 1000,
                  average1: stats.averageTemperature.toDouble(),
                  line0Color: AppSemanticColors.accentBlue(colorScheme),
                  line1Color: AppSemanticColors.accentSecondarySeries(
                    colorScheme,
                  ),
                  line0Title: '充入功率(W)',
                  line1Title: '温度(°C)',
                  height: 150,
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 12),
        BatteryHealthCard(health: chargingAnalysis.batteryHealth),
      ]);
    }

    final powerAnalysis = detail.powerAnalysis;
    if (powerAnalysis == null) {
      return SliverList.list(children: items);
    }

    return SliverMainAxisGroup(
      slivers: [
        SliverList.list(
          children: [
            ...items,
            const SizedBox(height: 12),
            if (powerAnalysis.screenOn.duration + powerAnalysis.screenOff.duration > 0)
              PowerStatsGrid(
                screenOn: powerAnalysis.screenOn,
                screenOff: powerAnalysis.screenOff,
              )
            else
              const SectionMessageCard(
                title: '样本数量不足，无法统计放电数据',
                glyph: AppGlyphs.info,
              ),
          ],
        ),
        AppUsageSliverSection(
          analysis: powerAnalysis,
          resolvedIconPaths: _resolvedIconPaths,
        ),
      ],
    );
  }
}

class _DetailSummaryCard extends StatelessWidget {
  const _DetailSummaryCard({
    required this.row,
    required this.headline,
    required this.dateRange,
    required this.firstPercentage,
    required this.lastPercentage,
    required this.continuousCharging,
  });

  final HistorySessionRowDto row;
  final String headline;
  final String dateRange;
  final int firstPercentage;
  final int lastPercentage;
  final bool continuousCharging;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final isWireless =
        row.ref.kind == SessionKindDto.charging &&
        row.chargeSource == ChargeSourceDto.wireless;

    return Card(
      inert: true,
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            dateRange,
            style: AppTextStyle.caption1
                .of(context, emphasized: true)
                .copyWith(color: colorScheme.onSurfaceVariant),
          ),
          const SizedBox(height: 6),
          FittedBox(
            fit: BoxFit.scaleDown,
            alignment: AlignmentDirectional.centerStart,
            child: Text(
              headline,
              maxLines: 1,
              softWrap: false,
              style: AppTextStyle.title1
                  .of(context, emphasized: true)
                  .copyWith(color: colorScheme.onSurface),
            ),
          ),
          const SizedBox(height: 6),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              HistoryLevelBadge(
                kind: row.ref.kind,
                firstPercentage: firstPercentage,
                lastPercentage: lastPercentage,
              ),
              if (isWireless)
                _MetaTag(
                  label: '无线充电',
                  background: colorScheme.secondaryContainer,
                  foreground: colorScheme.onSecondaryContainer,
                ),
            ],
          ),
          if (continuousCharging) ...[
            const SizedBox(height: 6),
            Text(
              '包含连续充电片段',
              style: AppTextStyle.caption1
                  .of(context)
                  .copyWith(color: colorScheme.onSurfaceVariant),
            ),
          ],
        ],
      ),
    );
  }
}

class _DetailChartCard extends StatelessWidget {
  const _DetailChartCard({
    required this.kind,
    required this.sampleCount,
    required this.durationSeconds,
    required this.chart,
    required this.chartFailed,
  });

  final SessionKindDto kind;
  final int sampleCount;
  final int durationSeconds;
  final HistoryBatteryChartDto? chart;
  final bool chartFailed;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final chartData = chart;

    return Card(
      inert: true,
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            kind == SessionKindDto.charging ? '充电时长' : '使用时长',
            style: context.listSubtitleStyle,
          ),
          Text(
            formatDuration(durationSeconds),
            style: AppTextStyle.pageTitle
                .of(context)
                .copyWith(
                  fontWeight: FontWeight.bold,
                  fontFeatures: const [FontFeature.tabularFigures()],
                ),
          ),
          const SizedBox(height: 12),
          if (sampleCount <= 10)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 28),
              child: Center(
                child: Text(
                  '样本数量不足，无法绘制曲线',
                  style: AppTextStyle.body
                      .of(context)
                      .copyWith(color: colorScheme.onSurfaceVariant),
                ),
              ),
            )
          else if (chartData != null && !chartFailed)
            HistoryBatteryChart(kind: kind, chart: chartData)
          else
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 28),
              child: Center(
                child: Text(
                  '图表数据不可用',
                  style: AppTextStyle.body
                      .of(context)
                      .copyWith(color: colorScheme.onSurfaceVariant),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

class _MetaTag extends StatelessWidget {
  const _MetaTag({
    required this.label,
    required this.background,
    required this.foreground,
  });

  final String label;
  final Color background;
  final Color foreground;

  @override
  Widget build(BuildContext context) {
    return DecoratedBox(
      decoration: BoxDecoration(
        color: background,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
        child: Text(
          label,
          style: AppTextStyle.caption1
              .of(context, emphasized: true)
              .copyWith(color: foreground),
        ),
      ),
    );
  }
}
