import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_router.dart';
import '../../app/app_theme.dart';
import '../../app/precise_current_scope.dart';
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
    required this.onPreciseCurrentChanged,
  });

  final AltocumulusRepository repository;
  final AppThemeController themeController;
  final ValueChanged<bool> onPreciseCurrentChanged;

  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage>
    with WidgetsBindingObserver {
  final ValueNotifier<bool> _loadingNotifier = ValueNotifier(false);
  AppSettingsDto? _settings;
  bool? _pendingPreciseCurrent;
  String? _errorMessage;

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

  void _showNotice(String message, {BannerLevel level = BannerLevel.info}) {
    if (mounted) {
      BannerHost.maybeOf(context)?.show(message, level: level);
    }
  }

  Future<void> _togglePreciseCurrent(bool enabled) async {
    if (_pendingPreciseCurrent != null) {
      return;
    }
    final onChanged = widget.onPreciseCurrentChanged;
    setState(() => _pendingPreciseCurrent = enabled);
    try {
      await widget.repository.setPreciseCurrent(enabled);
      onChanged(enabled);
    } catch (_) {
      _showNotice('精准电流设置保存失败', level: BannerLevel.warning);
    } finally {
      if (mounted) {
        setState(() => _pendingPreciseCurrent = null);
      }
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
      });
    } catch (_) {
      _showNotice('悬浮监视器切换失败', level: BannerLevel.warning);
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
      _showNotice(
        ok ? '已清除全部历史数据' : '清除失败，请重试',
        level: ok ? BannerLevel.info : BannerLevel.warning,
      );
    } catch (_) {
      _showNotice('清除失败，请重试', level: BannerLevel.warning);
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
    bool? floatMonitorRunning,
  }) => AppSettingsDto(
    preciseCurrent: base.preciseCurrent,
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
    final insets = context.listInsets;
    final chevronPadding = EdgeInsetsDirectional.only(
      start: insets.leading,
      end: insets.trailing - 6.0,
    );
    final iconColor = colorScheme.onSurfaceVariant;
    final chevron = GlyphIcon(
      Glyphs.chevronForward,
      color: colorScheme.onSurfaceVariant,
    );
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

    final version = Text(
      'v${settings.versionName} (${settings.versionCode})',
      style: AppTextStyle.caption1.of(context).copyWith(
        color: colorScheme.onSurfaceVariant,
        fontFeatures: const [FontFeature.tabularFigures()],
      ),
    );
    final largeText = _usesLargeSettingsText(context);

    return [
      ListenableBuilder(
        listenable: widget.themeController,
        builder: (context, _) => generateSection(
          title: '外观与液态玻璃',
          atTop: true,
          items: [
            _OptionListItem<LiquidGlassMode>(
              leading: GlyphIcon(AppGlyphs.glassLayer, color: iconColor),
              title: '液态玻璃档位',
              options: LiquidGlassMode.values,
              value: widget.themeController.liquidGlassMode,
              labelOf: (mode) => mode.label,
              onChanged: (mode) => widget.themeController.setLiquidGlassMode(
                mode,
                widget.repository,
              ),
            ),
            _OptionListItem<ThemeMode>(
              leading: GlyphIcon(AppGlyphs.appearance, color: iconColor),
              title: '外观模式',
              options: ThemeMode.values,
              value: widget.themeController.themeMode,
              labelOf: (mode) => mode.displayLabel,
              onChanged: (mode) =>
                  widget.themeController.setThemeMode(mode, widget.repository),
            ),
          ],
        ),
      ),
      generateSection(
        title: '电流与测量',
        footer: '开启时显示 mA / mW，关闭时显示 A / W',
        last: true,
        items: [
          DecorationListItem(
            onPressed: () => unawaited(_openCurrentAdjust()),
            contentPadding: chevronPadding,
            leading: GlyphIcon(AppGlyphs.tune, color: iconColor),
            title: const Text('电流调整与校准'),
            trailing: chevron,
          ),
          DecorationListItem(
            leading: GlyphIcon(AppGlyphs.bolt, color: iconColor),
            title: const ExcludeSemantics(child: Text('精准电流显示')),
            trailing: Switch(
              value:
                  _pendingPreciseCurrent ??
                  PreciseCurrentScope.of(
                    context,
                    fallback: settings.preciseCurrent,
                  ),
              semanticLabel: '精准电流显示',
              onChanged: _pendingPreciseCurrent == null
                  ? (value) => unawaited(_togglePreciseCurrent(value))
                  : null,
            ),
          ),
        ],
      ),
      generateSection(
        title: '附加功能',
        items: [
          DecorationListItem(
            leading: GlyphIcon(AppGlyphs.monitor, color: iconColor),
            title: const ExcludeSemantics(child: Text('实时悬浮窗监视器')),
            trailing: Switch(
              value: settings.floatMonitorRunning,
              semanticLabel: '实时悬浮窗监视器',
              onChanged: (_) => unawaited(_toggleFloatMonitor()),
            ),
          ),
          DecorationListItem(
            onPressed: () =>
                unawaited(widget.repository.openBatteryUsageSettings()),
            contentPadding: chevronPadding,
            leading: GlyphIcon(AppGlyphs.consumption, color: iconColor),
            title: const Text('系统电池使用状况'),
            trailing: chevron,
          ),
        ],
      ),
      generateSection(
        title: '后台与权限',
        footer: '无障碍权限用于采集应用切换与充放电历史记录',
        last: true,
        items: [
          DecorationListItem(
            onPressed: () =>
                unawaited(widget.repository.openAccessibilitySettings()),
            contentPadding: chevronPadding,
            leading: GlyphIcon(AppGlyphs.shield, color: iconColor),
            title: const Text('无障碍后台记录服务'),
            trailing: chevron,
          ),
          DecorationListItem(
            onPressed: () =>
                unawaited(widget.repository.openIgnoreBatteryOptimization()),
            contentPadding: chevronPadding,
            leading: GlyphIcon(AppGlyphs.batteryOptimize, color: iconColor),
            title: const Text('忽略电池优化'),
            trailing: chevron,
          ),
        ],
      ),
      generateSection(
        title: '数据管理与关于',
        last: true,
        items: [
          DecorationListItem(
            onPressed: () => unawaited(_confirmClearHistory()),
            leading: GlyphIcon(AppGlyphs.trash, color: colorScheme.error),
            title: Text(
              '清除全部历史数据',
              style: AppTextStyle.body
                  .of(context)
                  .copyWith(color: colorScheme.error),
            ),
          ),
          DecorationListItem(
            leading: GlyphIcon(AppGlyphs.info, color: iconColor),
            title: const Text('版本信息'),
            subtitle: largeText ? version : null,
            trailing: largeText ? null : version,
          ),
        ],
      ),
    ];
  }
}

class _OptionListItem<T> extends StatelessWidget {
  const _OptionListItem({
    required this.leading,
    required this.title,
    required this.options,
    required this.value,
    required this.labelOf,
    required this.onChanged,
  });

  static const _buttonPadding = 8.0;
  static const _pickerGlyphInset = 5.7;

  final Widget leading;
  final String title;
  final List<T> options;
  final T value;
  final String Function(T) labelOf;
  final ValueChanged<T> onChanged;

  @override
  Widget build(BuildContext context) {
    final insets = context.listInsets;
    final largeText = _usesLargeSettingsText(context);
    PopupOpen? openMenu;
    return DecorationListItem(
      leading: leading,
      title: Text(title),
      contentPadding: EdgeInsetsDirectional.only(
        start: insets.leading,
        end: insets.trailing - _buttonPadding - _pickerGlyphInset,
      ),
      onPressed: () => openMenu?.call(),
      trailing: PopupAnchor(
        targetBuilder: (open) {
          openMenu = open;
          return TextButton(
            onPressed: open,
            style: ButtonStyle.from(
              foregroundColor: context.colorScheme.onSurfaceVariant,
              textStyle: context.listTitleStyle,
              padding: const EdgeInsets.symmetric(horizontal: _buttonPadding),
            ),
            child: Row(
              mainAxisSize: MainAxisSize.min,
              spacing: 4,
              children: [
                Flexible(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 160),
                    child: largeText
                        ? Text(
                            labelOf(value),
                            textAlign: TextAlign.end,
                            maxLines: 2,
                          )
                        : PopupValueText(
                            labelOf(value),
                            alignment: AlignmentDirectional.centerEnd,
                          ),
                  ),
                ),
                const GlyphIcon(Glyphs.picker),
              ],
            ),
          );
        },
        popupBuilder: (_) => PopupMenu(
          items: [
            for (final option in options)
              PopupMenuItem(
                label: labelOf(option),
                checked: option == value,
                onPressed: () => onChanged(option),
              ),
          ],
        ),
      ),
    );
  }
}

bool _usesLargeSettingsText(BuildContext context) =>
    MediaQuery.textScalerOf(context).scale(AppTextStyle.body.size) >=
    AppTextStyle.body.size * 1.3;
