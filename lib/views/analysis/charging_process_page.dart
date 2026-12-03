import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/charts/cumulus_charts.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';

class ChargingProcessPage extends StatefulWidget {
  const ChargingProcessPage({super.key, required this.repository});

  final AltocumulusRepository repository;

  @override
  State<ChargingProcessPage> createState() => _ChargingProcessPageState();
}

class _ChargingProcessPageState extends State<ChargingProcessPage> {
  final ValueNotifier<bool> _loadingNotifier = ValueNotifier(false);
  ChargingAnalysisDto? _data;
  String? _errorMessage;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  @override
  void dispose() {
    _loadingNotifier.dispose();
    super.dispose();
  }

  Future<void> _load() async {
    if (mounted) {
      _loadingNotifier.value = true;
      if (_errorMessage != null) {
        setState(() {
          _errorMessage = null;
        });
      }
    }
    try {
      final result = await widget.repository.getChargingAnalysis();
      if (!mounted) {
        return;
      }
      setState(() {
        _data = result;
        _errorMessage = null;
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _errorMessage = '充电分析数据读取失败，请重试';
      });
    } finally {
      if (mounted) {
        _loadingNotifier.value = false;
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
      title: const Text('充电分析'),
      loading: _loadingNotifier,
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
              children: _buildBodyItems(context, colorScheme),
            ),
          ),
        ],
      ),
    );
  }

  List<Widget> _buildBodyItems(BuildContext context, ColorScheme colorScheme) {
    final data = _data;
    if (_errorMessage != null && data == null) {
      return [
        SectionMessageCard(
          title: _errorMessage!,
          glyph: AppGlyphs.warning,
          isWarning: true,
          actionLabel: '重试',
          onAction: () => unawaited(_load()),
        ),
      ];
    }

    if (data == null) {
      return const [
        Card(
          inert: true,
          padding: EdgeInsets.symmetric(horizontal: 16, vertical: 28),
          child: Center(child: Text('正在分析最近一次充电数据…')),
        ),
      ];
    }

    final stats = data.chargingStats;
    final averagePower = stats.averagePower;
    final hasLevelCurve = stats.percentageDataPoints.length >= 2;
    final hasCurveData =
        stats.powerDataPoints.length >= 2 ||
        stats.temperatureDataPoints.length >= 2;

    return [
      if (hasLevelCurve) ...[
        ChargingStatsGrid(stats: stats),
        const SizedBox(height: 12),
        Card(
          inert: true,
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '电池充电曲线',
                style: AppTextStyle.subheadline
                    .of(context, emphasized: true)
                    .copyWith(color: colorScheme.primary),
              ),
              const SizedBox(height: 12),
              SingleLineChart(
                points: stats.percentageDataPoints,
                lineColor: AppSemanticColors.cellularGreen(colorScheme),
                yAxisMaxValue: 100,
                height: 150,
              ),
            ],
          ),
        ),
      ],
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
            if (hasCurveData)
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
              )
            else
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 28),
                child: Center(
                  child: Text(
                    '暂无足够充电曲线采样数据',
                    style: AppTextStyle.body
                        .of(context)
                        .copyWith(color: colorScheme.onSurfaceVariant),
                  ),
                ),
              ),
          ],
        ),
      ),
      const SizedBox(height: 12),
      BatteryHealthCard(health: data.batteryHealth),
    ];
  }
}
