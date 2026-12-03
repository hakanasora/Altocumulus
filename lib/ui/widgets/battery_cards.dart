import 'dart:io';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../app/precise_current_scope.dart';
import '../../bridge/altocumulus_repository.dart';
import '../charts/cumulus_charts.dart';
import '../formatters.dart';
import '../icons/app_glyphs.dart';

class StatGridItem {
  const StatGridItem({required this.label, required this.value});

  final String label;
  final String value;
}

class PowerStatsGrid extends StatelessWidget {
  const PowerStatsGrid({
    super.key,
    required this.screenOn,
    required this.screenOff,
  });

  final ScreenPowerStatsDto screenOn;
  final ScreenPowerStatsDto screenOff;

  @override
  Widget build(BuildContext context) {
    final preciseCurrent = PreciseCurrentScope.of(context);
    return _StatGridCard(
      items: [
        StatGridItem(label: '亮屏耗电', value: '${screenOn.usedPercentage}%'),
        StatGridItem(
          label: '亮屏平均功耗',
          value: formatPower(
            screenOn.averagePower,
            preciseCurrent: preciseCurrent,
          ),
        ),
        StatGridItem(label: '亮屏时长', value: formatDuration(screenOn.duration)),
        StatGridItem(label: '熄屏耗电', value: '${screenOff.usedPercentage}%'),
        StatGridItem(
          label: '熄屏平均功耗',
          value: formatPower(
            screenOff.averagePower,
            preciseCurrent: preciseCurrent,
          ),
        ),
        StatGridItem(label: '熄屏时长', value: formatDuration(screenOff.duration)),
      ],
    );
  }
}

class ChargingStatsGrid extends StatelessWidget {
  const ChargingStatsGrid({
    super.key,
    required this.stats,
    this.durationLabel = '充电时长',
  });

  final BatteryStatsReportDto stats;
  final String durationLabel;

  @override
  Widget build(BuildContext context) {
    final preciseCurrent = PreciseCurrentScope.of(context);
    final pctDiff = stats.percentageDifference;
    final pctLabel = switch (pctDiff ?? 0) {
      < 0 => '电量回落',
      > 0 => '充入电量',
      _ => '电量净变化',
    };
    return _StatGridCard(
      items: [
        StatGridItem(label: durationLabel, value: formatDuration(stats.duration)),
        StatGridItem(
          label: pctLabel,
          value: pctDiff == null ? '—' : '${pctDiff.abs()}%',
        ),
        StatGridItem(
          label: '最高充入功率',
          value: formatPower(stats.maxPower, preciseCurrent: preciseCurrent),
        ),
        StatGridItem(
          label: '平均充入功率',
          value: formatPower(
            stats.averagePower,
            preciseCurrent: preciseCurrent,
          ),
        ),
        StatGridItem(label: '最高温度', value: '${stats.maxTemperature}°C'),
        StatGridItem(label: '平均温度', value: '${stats.averageTemperature}°C'),
      ],
    );
  }
}

class _StatGridCard extends StatelessWidget {
  const _StatGridCard({required this.items});

  final List<StatGridItem> items;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final labelStyle = AppTextStyle.caption1
        .of(context)
        .copyWith(
          color: colorScheme.onSurfaceVariant,
          fontWeight: FontWeight.w500,
        );
    final valueStyle = AppTextStyle.subheadline
        .of(context, emphasized: true)
        .copyWith(color: AppSemanticColors.accentBlue(colorScheme));

    final firstRow = items.take(3).toList(growable: false);
    final secondRow = items.skip(3).take(3).toList(growable: false);

    return Card(
      inert: true,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
      child: Column(
        children: [
          _buildRow(firstRow, labelStyle, valueStyle),
          if (secondRow.isNotEmpty) ...[
            const SizedBox(height: 12),
            _buildRow(secondRow, labelStyle, valueStyle),
          ],
        ],
      ),
    );
  }

  Widget _buildRow(
    List<StatGridItem> rowItems,
    TextStyle labelStyle,
    TextStyle valueStyle,
  ) {
    return Row(
      children: [
        for (final item in rowItems)
          Expanded(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  item.label,
                  style: labelStyle,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 4),
                Text(
                  item.value,
                  style: valueStyle,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
      ],
    );
  }
}

class BatteryHealthCard extends StatelessWidget {
  const BatteryHealthCard({super.key, required this.health});

  final BatteryHealthDto health;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final designCapacity = health.device.capacityMah;
    // Backend accumulates mWh; divide by 3.85V nominal cell voltage to express mAh.
    final estimatingMah = (health.estimatingCapacity / 3.85).round();
    final chargedMah = (health.totalChargedCapacity / 3.85).round();
    final healthPercent = designCapacity > 0 && estimatingMah > 0
        ? (estimatingMah * 100 / designCapacity)
              .clamp(0, 200)
              .toStringAsFixed(1)
        : null;

    return Card(
      inert: true,
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text(
                '电池健康估计',
                style: AppTextStyle.subheadline
                    .of(context, emphasized: true)
                    .copyWith(color: colorScheme.primary),
              ),
              const Spacer(),
              if (healthPercent != null)
                Text(
                  '$healthPercent%',
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(
                        color: AppSemanticColors.accentBlue(colorScheme),
                      ),
                ),
            ],
          ),
          if (health.asOf != null && health.asOf!.isNotEmpty) ...[
            const SizedBox(height: 4),
            Text(
              '统计截止 ${health.asOf}',
              style: AppTextStyle.caption1
                  .of(context)
                  .copyWith(color: colorScheme.onSurfaceVariant),
            ),
          ],
          const SizedBox(height: 10),
          _HealthMetricRow(
            label: '估计电池容量',
            value: estimatingMah > 0 ? '$estimatingMah mAh' : '样本不足',
          ),
          _HealthMetricRow(
            label: '标称设计容量',
            value: designCapacity > 0 ? '$designCapacity mAh' : '未知',
          ),
          _HealthMetricRow(label: '有效样本数', value: '${health.sampleSize}'),
          _HealthMetricRow(
            label: '累计统计充入',
            value: '${health.totalChargedPercentage}% ($chargedMah mAh)',
          ),
          _HealthMetricRow(label: '系统电池状态', value: health.device.healthText),
          _HealthMetricRow(label: '电池技术', value: health.device.technology),
          if (health.device.cycles > 0)
            _HealthMetricRow(label: '系统循环次数', value: '${health.device.cycles}'),
        ],
      ),
    );
  }
}

class _HealthMetricRow extends StatelessWidget {
  const _HealthMetricRow({required this.label, required this.value});

  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        children: [
          Text(
            label,
            style: AppTextStyle.footnote
                .of(context)
                .copyWith(color: colorScheme.onSurfaceVariant),
          ),
          const Spacer(),
          Text(
            value,
            style: AppTextStyle.subheadline
                .of(context, emphasized: true)
                .copyWith(
                  color: colorScheme.onSurface,
                  fontWeight: FontWeight.w500,
                ),
          ),
        ],
      ),
    );
  }
}

class AppUsageSliverSection extends StatelessWidget {
  const AppUsageSliverSection({
    super.key,
    required this.analysis,
    required this.resolvedIconPaths,
  });

  final PowerConsumptionAnalysisDto analysis;
  final Map<String, String> resolvedIconPaths;

  @override
  Widget build(BuildContext context) {
    const title = '应用耗电详情';
    if (analysis.appEntries.isEmpty) {
      return SliverToBoxAdapter(
        child: generateSection(
          title: title,
          items: const [DecorationListItem(title: Text('暂无应用耗电数据'))],
        ),
      );
    }
    return generateSliverSection(
      title: title,
      items: analysis.appEntries,
      itemBuilder: (entry) => AppUsageTile(
        key: ValueKey(entry.packageName),
        entry: entry,
        resolvedIconPath: resolvedIconPaths[entry.packageName],
      ),
    );
  }
}

class AppUsageTile extends StatefulWidget {
  const AppUsageTile({
    super.key,
    required this.entry,
    this.resolvedIconPath,
  });

  final AppUsageEntryDto entry;
  final String? resolvedIconPath;

  @override
  State<AppUsageTile> createState() => _AppUsageTileState();
}

class _AppUsageTileState extends State<AppUsageTile> {
  bool _expanded = false;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final entry = widget.entry;
    final report = entry.report;
    final preciseCurrent = PreciseCurrentScope.of(context);
    final averagePowerMw = report.averagePower;
    final averagePower = formatPower(
      averagePowerMw,
      preciseCurrent: preciseCurrent,
    );
    final iconPath = widget.resolvedIconPath ?? entry.iconPath;
    final usagePercent = appUsagePercentText(entry.usedPercentage);

    return Semantics(
      expanded: _expanded,
      child: DecorationListItem(
        onPressed: () => setState(() => _expanded = !_expanded),
        alignment: ListRowAlignment.top,
        horizontalTitleGap: 12,
        minVerticalPadding: 12,
        leading: _AppIconBox(iconPath: iconPath),
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        entry.displayName,
                        style: AppTextStyle.headline.of(context),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      const SizedBox(height: 3),
                      Text(
                        '使用时间: ${formatDuration(report.duration)}',
                        style: AppTextStyle.footnote.of(context).toLighter,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                Column(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  children: [
                    Text(
                      usagePercent,
                      style: AppTextStyle.subheadline
                          .of(context, emphasized: true)
                          .copyWith(
                            color: AppSemanticColors.accentBlue(colorScheme),
                          ),
                    ),
                    Text(
                      '$averagePower · ${report.averageTemperature}°C',
                      style: AppTextStyle.footnote.of(context).toLighter,
                    ),
                  ],
                ),
              ],
            ),
            AnimatedSize(
              duration: const Duration(milliseconds: 220),
              curve: Curves.easeOutCubic,
              child: _expanded
                  ? Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          MultiLineChart(
                            series0: report.powerDataPoints,
                            series1: report.temperatureDataPoints,
                            average0: averagePowerMw == null
                                ? null
                                : averagePowerMw / 1000,
                            average1: report.averageTemperature.toDouble(),
                            line0Color: AppSemanticColors.accentBlue(
                              colorScheme,
                            ),
                            line1Color: AppSemanticColors.accentSecondarySeries(
                              colorScheme,
                            ),
                            line0Title: '功率(W)',
                            line1Title: '温度(°C)',
                            height: 128,
                          ),
                          const SizedBox(height: 8),
                          _AppUsageStats(
                            maxPower: formatPower(
                              report.maxPower,
                              preciseCurrent: preciseCurrent,
                            ),
                            averagePower: averagePower,
                            maxTemperature: report.maxTemperature,
                            averageTemperature: report.averageTemperature,
                          ),
                        ],
                      ),
                    )
                  : const SizedBox.shrink(),
            ),
          ],
        ),
      ),
    );
  }
}

class _AppUsageStats extends StatelessWidget {
  const _AppUsageStats({
    required this.maxPower,
    required this.averagePower,
    required this.maxTemperature,
    required this.averageTemperature,
  });

  final String maxPower;
  final String averagePower;
  final int maxTemperature;
  final int averageTemperature;

  @override
  Widget build(BuildContext context) {
    return DefaultTextStyle(
      style: context.listCaptionStyle.copyWith(
        fontFeatures: const [FontFeature.tabularFigures()],
      ),
      child: Table(
        defaultVerticalAlignment: TableCellVerticalAlignment.baseline,
        textBaseline: TextBaseline.alphabetic,
        children: [
          TableRow(
            children: [
              Padding(
                padding: const EdgeInsetsDirectional.only(end: 8),
                child: Text('最高功耗 $maxPower'),
              ),
              Text('平均功耗 $averagePower'),
            ],
          ),
          TableRow(
            children: [
              Padding(
                padding: const EdgeInsetsDirectional.only(top: 4, end: 8),
                child: Text('最高温度 $maxTemperature °C'),
              ),
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text('平均温度 $averageTemperature °C'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _AppIconBox extends StatelessWidget {
  const _AppIconBox({required this.iconPath});

  final String? iconPath;

  static const double _size = 40;
  static const _fallbackAsset =
      'android/app/src/main/res/mipmap-xxxhdpi/default_app_icon.webp';

  @override
  Widget build(BuildContext context) {
    final path = iconPath;
    final fallback = Image.asset(_fallbackAsset, fit: BoxFit.contain);
    return SizedBox.square(
      dimension: _size,
      child: path == null || path.isEmpty
          ? fallback
          : Image.file(
              File(path),
              fit: BoxFit.contain,
              errorBuilder: (_, _, _) => fallback,
            ),
    );
  }
}

class HistoryLevelBadge extends StatelessWidget {
  const HistoryLevelBadge({
    super.key,
    required this.kind,
    required this.firstPercentage,
    required this.lastPercentage,
    this.compact = false,
  });

  final SessionKindDto kind;
  final int firstPercentage;
  final int lastPercentage;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final bg = kind == SessionKindDto.charging
        ? AppSemanticColors.chargingBadgeBg(colorScheme)
        : AppSemanticColors.dischargingBadgeBg(colorScheme);
    final fg = kind == SessionKindDto.charging
        ? AppSemanticColors.chargingBadgeFg(colorScheme)
        : AppSemanticColors.dischargingBadgeFg(colorScheme);
    final style = (compact ? AppTextStyle.caption1 : AppTextStyle.subheadline)
        .of(context, emphasized: true)
        .copyWith(color: fg);
    final first = firstPercentage >= 0 && firstPercentage <= 100
        ? '$firstPercentage%'
        : '—';
    final last = lastPercentage >= 0 && lastPercentage <= 100
        ? '$lastPercentage%'
        : '—';

    return Semantics(
      label: '${first == '—' ? '起始电量未知' : first} 到 ${last == '—' ? '结束电量未知' : last}',
      child: ExcludeSemantics(
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: bg,
            borderRadius: BorderRadius.circular(999),
          ),
          child: Padding(
            padding: EdgeInsets.symmetric(
              horizontal: compact ? 8 : 12,
              vertical: compact ? 3 : 5,
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(first, style: style),
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 4),
                  child: Text('→', style: style),
                ),
                Text(last, style: style),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class SectionMessageCard extends StatelessWidget {
  const SectionMessageCard({
    super.key,
    required this.title,
    this.subtitle,
    this.glyph,
    this.actionLabel,
    this.onAction,
    this.isWarning = false,
  });

  final String title;
  final String? subtitle;
  final Glyph? glyph;
  final String? actionLabel;
  final VoidCallback? onAction;
  final bool isWarning;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final accentColor = isWarning
        ? colorScheme.error
        : AppSemanticColors.accentBlue(colorScheme);

    return Card(
      inert: true,
      isError: isWarning,
      padding: const EdgeInsets.all(14),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.center,
        children: [
          if (glyph != null) ...[
            GlyphIcon(glyph ?? AppGlyphs.warning, size: 20, color: accentColor),
            const SizedBox(width: 12),
          ],
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: AppTextStyle.subheadline
                      .of(context, emphasized: true)
                      .copyWith(color: colorScheme.onSurface),
                ),
                if (subtitle != null && subtitle!.isNotEmpty) ...[
                  const SizedBox(height: 3),
                  Text(
                    subtitle!,
                    style: AppTextStyle.caption1
                        .of(context)
                        .copyWith(color: colorScheme.onSurfaceVariant),
                  ),
                ],
              ],
            ),
          ),
          if (actionLabel != null && onAction != null) ...[
            const SizedBox(width: 10),
            FilledButton(onPressed: onAction, child: Text(actionLabel!)),
          ],
        ],
      ),
    );
  }
}
