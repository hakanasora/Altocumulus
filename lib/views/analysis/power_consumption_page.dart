import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../bridge/altocumulus_repository.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';

class PowerConsumptionPage extends StatefulWidget {
  const PowerConsumptionPage({super.key, required this.repository});

  final AltocumulusRepository repository;

  @override
  State<PowerConsumptionPage> createState() => _PowerConsumptionPageState();
}

class _PowerConsumptionPageState extends State<PowerConsumptionPage> {
  final ValueNotifier<bool> _loadingNotifier = ValueNotifier(false);
  PowerConsumptionAnalysisDto? _data;
  String? _errorMessage;
  Map<String, String> _resolvedIcons = const {};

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
      final result = await widget.repository.getPowerConsumptionAnalysis();
      if (!mounted) {
        return;
      }
      setState(() {
        _data = result;
        _errorMessage = null;
      });
      unawaited(_hydrateIcons(result.appEntries));
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _errorMessage = '耗电分析数据读取失败，请重试';
      });
    } finally {
      if (mounted) {
        _loadingNotifier.value = false;
      }
    }
  }

  Future<void> _hydrateIcons(List<AppUsageEntryDto> entries) async {
    final missingPackages = <String>[
      for (final entry in entries)
        if ((entry.iconPath == null || entry.iconPath!.isEmpty) &&
            !_resolvedIcons.containsKey(entry.packageName))
          entry.packageName,
    ];
    if (missingPackages.isEmpty) {
      return;
    }
    try {
      final resolved = await widget.repository.resolveAppIconPaths(
        missingPackages,
      );
      if (!mounted || resolved.isEmpty) {
        return;
      }
      setState(() {
        _resolvedIcons = {..._resolvedIcons, ...resolved};
      });
    } catch (_) {
      // Keep fallback app icons when icon resolution fails.
    }
  }

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final horizontalInset = context.listInsets.margin;
    final topPadding = context.contentTopPadding;
    final bottomPadding = context.bottomInset + 20;

    return AppScaffold(
      title: const Text('耗电分析'),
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
            sliver: _buildContentSliver(context, colorScheme),
          ),
        ],
      ),
    );
  }

  Widget _buildContentSliver(BuildContext context, ColorScheme colorScheme) {
    final data = _data;
    if (_errorMessage != null && data == null) {
      return SliverToBoxAdapter(
        child: SectionMessageCard(
          title: _errorMessage!,
          glyph: AppGlyphs.warning,
          isWarning: true,
          actionLabel: '重试',
          onAction: () => unawaited(_load()),
        ),
      );
    }

    if (data == null) {
      return const SliverToBoxAdapter(
        child: Card(
          inert: true,
          padding: EdgeInsets.symmetric(horizontal: 16, vertical: 28),
          child: Center(child: Text('正在分析最近一次放电耗电数据…')),
        ),
      );
    }

    final entries = data.appEntries;
    return SliverList.builder(
      itemCount: entries.isEmpty ? 3 : entries.length + 2,
      itemBuilder: (context, index) {
        if (index == 0) {
          return PowerStatsGrid(
            screenOn: data.screenOn,
            screenOff: data.screenOff,
          );
        }
        if (index == 1) {
          return Padding(
            padding: const EdgeInsets.only(top: 16, bottom: 10),
            child: Text(
              '应用耗电详情',
              style: AppTextStyle.subheadline
                  .of(context, emphasized: true)
                  .copyWith(color: colorScheme.onSurface),
            ),
          );
        }
        if (entries.isEmpty) {
          return const Card(
            inert: true,
            padding: EdgeInsets.symmetric(horizontal: 16, vertical: 28),
            child: Center(child: Text('暂无应用耗电数据')),
          );
        }
        final entry = entries[index - 2];
        return Padding(
          padding: EdgeInsets.only(
            bottom: index - 2 == entries.length - 1 ? 0 : 10,
          ),
          child: AppUsageTile(
            entry: entry,
            screenOn: data.screenOn,
            resolvedIconPath: _resolvedIcons[entry.packageName],
          ),
        );
      },
    );
  }
}
