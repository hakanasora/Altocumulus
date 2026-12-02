import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_router.dart';
import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../../ui/widgets/battery_cards.dart';
import 'current_adjust_page.dart';

class SettingsPage extends StatefulWidget {
  const SettingsPage({
    super.key,
    required this.repository,
    required this.themeController,
  });

  final AltocumulusRepository repository;
  final AppThemeController themeController;

  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage>
    with WidgetsBindingObserver {
  final ValueNotifier<bool> _loadingNotifier = ValueNotifier(false);
  AppSettingsDto? _settings;
  String? _errorMessage;
  String? _statusNotice;
  bool _statusIsWarning = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_loadSettings());
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed &&
        mounted &&
        PageActivityScope.isActiveOf(context)) {
      unawaited(_loadSettings());
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _loadingNotifier.dispose();
    super.dispose();
  }

  Future<void> _loadSettings() async {
    if (mounted) {
      _loadingNotifier.value = true;
    }
    try {
      final result = await widget.repository.getSettings();
      if (!mounted) {
        return;
      }
      setState(() {
        _settings = result;
        _errorMessage = null;
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      if (_settings == null) {
        setState(() {
          _errorMessage = '设置读取失败，请重试';
        });
      }
    } finally {
      if (mounted) {
        _loadingNotifier.value = false;
      }
    }
  }

  Future<void> _togglePreciseCurrent(bool enabled) async {
    final current = _settings;
    if (current == null) {
      return;
    }
    setState(() {
      _settings = _copySettings(current, preciseCurrent: enabled);
    });
    try {
      await widget.repository.setPreciseCurrent(enabled);
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _settings = current;
        _statusNotice = '精准电流设置保存失败';
        _statusIsWarning = true;
      });
    }
  }

  Future<void> _toggleFloatMonitor() async {
    final current = _settings;
    if (current == null) {
      return;
    }
    try {
      final running = await widget.repository.toggleFloatMonitor();
      if (!mounted) {
        return;
      }
      setState(() {
        _settings = _copySettings(current, floatMonitorRunning: running);
        _statusNotice = null;
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _statusNotice = '悬浮监视器切换失败';
        _statusIsWarning = true;
      });
    }
  }

  Future<void> _confirmClearHistory() async {
    final confirmed = await showFloatingDialog<bool>(
      context: context,
      child: AlertDialog(
        title: '清除全部历史数据',
        destructive: true,
        actions: [
          TextButton(
            onPressed: () => Navigator.of(context).pop(false),
            child: const Text('取消'),
          ),
          TextButton(
            onPressed: () => Navigator.of(context).pop(true),
            child: const Text('清除'),
          ),
        ],
        child: const Text('确定删除所有充放电历史记录？此操作不可恢复。'),
      ),
    );
    if (!mounted || confirmed != true) {
      return;
    }
    _loadingNotifier.value = true;
    try {
      final ok = await widget.repository.deleteAllHistoryData();
      if (!mounted) {
        return;
      }
      setState(() {
        _statusNotice = ok ? '已清除全部历史数据' : '清除失败，请重试';
        _statusIsWarning = !ok;
      });
    } catch (_) {
      if (!mounted) {
        return;
      }
      setState(() {
        _statusNotice = '清除失败，请重试';
        _statusIsWarning = true;
      });
    } finally {
      if (mounted) {
        _loadingNotifier.value = false;
      }
    }
  }

  Future<void> _openCurrentAdjust() async {
    await Navigator.of(context).push(
      buildAppPageRoute<void>(
        builder: (_) => CurrentAdjustPage(repository: widget.repository),
      ),
    );
    if (mounted) {
      unawaited(_loadSettings());
    }
  }

  static AppSettingsDto _copySettings(
    AppSettingsDto base, {
    bool? preciseCurrent,
    bool? floatMonitorRunning,
  }) => AppSettingsDto(
    preciseCurrent: preciseCurrent ?? base.preciseCurrent,
    floatMonitorRunning: floatMonitorRunning ?? base.floatMonitorRunning,
    accessibilityEnabled: base.accessibilityEnabled,
    currentAdjusted: base.currentAdjusted,
    liquidGlassMode: base.liquidGlassMode,
    themeMode: base.themeMode,
    versionName: base.versionName,
    versionCode: base.versionCode,
  );

  @override
  Widget build(BuildContext context) {
    final horizontalInset = context.listInsets.margin;
    final topPadding = context.contentTopPadding;
    final bottomPadding = context.bottomInset + 20;

    return AppScaffold(
      title: const Text('设置'),
      showBackButton: false,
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
            sliver: SliverList.list(children: _buildItems(context)),
          ),
        ],
      ),
    );
  }

  List<Widget> _buildItems(BuildContext context) {
    final colorScheme = context.colorScheme;
    final settings = _settings;

    if (_errorMessage != null && settings == null) {
      return [
        SectionMessageCard(
          title: _errorMessage!,
          isWarning: true,
          glyph: AppGlyphs.warning,
          actionLabel: '重试',
          onAction: () => unawaited(_loadSettings()),
        ),
      ];
    }

    if (settings == null) {
      return const [
        Card(
          inert: true,
          padding: EdgeInsets.symmetric(vertical: 28),
          child: Center(child: Text('正在读取设置…')),
        ),
      ];
    }

    return [
      if (_statusNotice != null) ...[
        SectionMessageCard(
          title: _statusNotice!,
          glyph: _statusIsWarning ? AppGlyphs.warning : AppGlyphs.info,
          isWarning: _statusIsWarning,
        ),
        const SizedBox(height: 12),
      ],
      const _SectionHeader(title: '外观与液态玻璃'),
      Card(
        inert: true,
        padding: const EdgeInsets.all(14),
        child: ListenableBuilder(
          listenable: widget.themeController,
          builder: (context, _) => Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              _SegmentOptionRow<LiquidGlassMode>(
                glyph: AppGlyphs.glassLayer,
                title: '液态玻璃档位',
                options: LiquidGlassMode.values,
                selected: widget.themeController.liquidGlassMode,
                labelOf: (mode) => mode.label,
                onSelected: (mode) => widget.themeController.setLiquidGlassMode(
                  mode,
                  widget.repository,
                ),
              ),
              const SizedBox(height: 14),
              _SegmentOptionRow<ThemeMode>(
                glyph: AppGlyphs.appearance,
                title: '外观模式',
                options: ThemeMode.values,
                selected: widget.themeController.themeMode,
                labelOf: (mode) => mode.displayLabel,
                onSelected: (mode) => widget.themeController.setThemeMode(
                  mode,
                  widget.repository,
                ),
              ),
            ],
          ),
        ),
      ),
      const SizedBox(height: 16),
      const _SectionHeader(title: '电流与测量'),
      Card(
        inert: true,
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.bolt,
            size: 20,
            color: AppSemanticColors.accentBlue(colorScheme),
          ),
          title: const Text('精准电流显示'),
          subtitle: const Text('开启后以 mA / mW 展示实时采样值'),
          trailing: Switch(
            value: settings.preciseCurrent,
            semanticLabel: '精准电流显示',
            onChanged: (value) => unawaited(_togglePreciseCurrent(value)),
          ),
        ),
      ),
      const SizedBox(height: 10),
      Card(
        onPressed: () => unawaited(_openCurrentAdjust()),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.tune,
            size: 20,
            color: AppSemanticColors.accentBlue(colorScheme),
          ),
          title: const Text('电流调整与校准'),
          subtitle: const Text('适配不同设备的充放电电流正负号、单位及双电芯倍率'),
          trailing: _StatusBadge(
            label: settings.currentAdjusted ? '已校准' : '待校准',
            highlighted: settings.currentAdjusted,
          ),
        ),
      ),
      const SizedBox(height: 16),
      const _SectionHeader(title: '附加功能'),
      Card(
        inert: true,
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.monitor,
            size: 20,
            color: AppSemanticColors.accentBlue(colorScheme),
          ),
          title: const Text('实时悬浮窗监视器'),
          subtitle: const Text('在屏幕上叠加显示实时功耗、电流与温度'),
          trailing: Switch(
            value: settings.floatMonitorRunning,
            semanticLabel: '实时悬浮窗监视器',
            onChanged: (_) => unawaited(_toggleFloatMonitor()),
          ),
        ),
      ),
      const SizedBox(height: 10),
      Card(
        onPressed: () =>
            unawaited(widget.repository.openBatteryUsageSettings()),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.consumption,
            size: 20,
            color: AppSemanticColors.cellularGreen(colorScheme),
          ),
          title: const Text('系统电池使用状况'),
          subtitle: const Text('打开 Android 系统原生耗电详情页面'),
          trailing: Text(
            '打开',
            style: AppTextStyle.caption1
                .of(context, emphasized: true)
                .copyWith(color: AppSemanticColors.accentBlue(colorScheme)),
          ),
        ),
      ),
      const SizedBox(height: 16),
      const _SectionHeader(title: '后台与权限'),
      Card(
        onPressed: () =>
            unawaited(widget.repository.openAccessibilitySettings()),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.shield,
            size: 20,
            color: settings.accessibilityEnabled
                ? AppSemanticColors.cellularGreen(colorScheme)
                : colorScheme.error,
          ),
          title: const Text('无障碍后台记录服务'),
          subtitle: const Text('用于采集应用切换与充放电历史记录'),
          trailing: _StatusBadge(
            label: settings.accessibilityEnabled ? '运行中' : '未开启',
            highlighted: settings.accessibilityEnabled,
            isWarning: !settings.accessibilityEnabled,
          ),
        ),
      ),
      const SizedBox(height: 10),
      Card(
        onPressed: () =>
            unawaited(widget.repository.openIgnoreBatteryOptimization()),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.batteryOptimize,
            size: 20,
            color: AppSemanticColors.accentBlue(colorScheme),
          ),
          title: const Text('忽略电池优化'),
          subtitle: const Text('减少系统后台冻结导致的历史记录中断'),
          trailing: Text(
            '前往',
            style: AppTextStyle.caption1
                .of(context, emphasized: true)
                .copyWith(color: AppSemanticColors.accentBlue(colorScheme)),
          ),
        ),
      ),
      const SizedBox(height: 16),
      const _SectionHeader(title: '数据管理与关于'),
      Card(
        onPressed: () => unawaited(_confirmClearHistory()),
        isError: true,
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.trash,
            size: 20,
            color: colorScheme.error,
          ),
          title: Text(
            '清除全部历史数据',
            style: AppTextStyle.body
                .of(context, emphasized: true)
                .copyWith(color: colorScheme.error),
          ),
          subtitle: const Text('清空本地电池采样数据库，保留校准设置'),
        ),
      ),
      const SizedBox(height: 10),
      Card(
        inert: true,
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: ListRow(
          padding: EdgeInsets.zero,
          leading: GlyphIcon(
            AppGlyphs.info,
            size: 20,
            color: colorScheme.onSurfaceVariant,
          ),
          title: const Text('版本信息'),
          trailing: Text(
            'v${settings.versionName} (${settings.versionCode})',
            style: AppTextStyle.caption1
                .of(context)
                .copyWith(
                  color: colorScheme.onSurfaceVariant,
                  fontFeatures: const [FontFeature.tabularFigures()],
                ),
          ),
        ),
      ),
    ];
  }
}

class _SectionHeader extends StatelessWidget {
  const _SectionHeader({required this.title});

  final String title;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Padding(
      padding: const EdgeInsets.only(left: 4, bottom: 8),
      child: Text(
        title,
        style: AppTextStyle.subheadline
            .of(context, emphasized: true)
            .copyWith(color: colorScheme.primary),
      ),
    );
  }
}

class _SegmentOptionRow<T> extends StatelessWidget {
  const _SegmentOptionRow({
    required this.glyph,
    required this.title,
    required this.options,
    required this.selected,
    required this.labelOf,
    required this.onSelected,
  });

  final Glyph glyph;
  final String title;
  final List<T> options;
  final T selected;
  final String Function(T) labelOf;
  final ValueChanged<T> onSelected;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            GlyphIcon(
              glyph,
              size: 18,
              color: AppSemanticColors.accentBlue(colorScheme),
            ),
            const SizedBox(width: 8),
            Text(
              title,
              style: AppTextStyle.subheadline
                  .of(context, emphasized: true)
                  .copyWith(color: colorScheme.onSurface),
            ),
          ],
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            for (var i = 0; i < options.length; i++) ...[
              if (i > 0) const SizedBox(width: 8),
              Expanded(
                child: _OptionChip(
                  label: labelOf(options[i]),
                  selected: options[i] == selected,
                  onTap: () => onSelected(options[i]),
                ),
              ),
            ],
          ],
        ),
      ],
    );
  }
}

class _OptionChip extends StatelessWidget {
  const _OptionChip({
    required this.label,
    required this.selected,
    required this.onTap,
  });

  final String label;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    return GestureDetector(
      onTap: onTap,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: selected
              ? colorScheme.primaryContainer
              : colorScheme.surfaceContainerHighest,
          borderRadius: BorderRadius.circular(AppCorner.sm),
        ),
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 9),
          child: Center(
            child: Text(
              label,
              style: AppTextStyle.caption1
                  .of(context, emphasized: selected)
                  .copyWith(
                    color: selected
                        ? colorScheme.onPrimaryContainer
                        : colorScheme.onSurfaceVariant,
                  ),
            ),
          ),
        ),
      ),
    );
  }
}

class _StatusBadge extends StatelessWidget {
  const _StatusBadge({
    required this.label,
    required this.highlighted,
    this.isWarning = false,
  });

  final String label;
  final bool highlighted;
  final bool isWarning;

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final bg = isWarning
        ? colorScheme.errorContainer
        : (highlighted
              ? AppSemanticColors.chargingBadgeBg(colorScheme)
              : colorScheme.surfaceContainerHighest);
    final fg = isWarning
        ? colorScheme.onErrorContainer
        : (highlighted
              ? AppSemanticColors.chargingBadgeFg(colorScheme)
              : colorScheme.onSurfaceVariant);

    return DecoratedBox(
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
        child: Text(
          label,
          style: AppTextStyle.caption1
              .of(context, emphasized: true)
              .copyWith(color: fg),
        ),
      ),
    );
  }
}
