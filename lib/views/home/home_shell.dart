import 'dart:async';

import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../../app/app_router.dart';
import '../../app/app_theme.dart';
import '../../bridge/altocumulus_repository.dart';
import '../../ui/icons/app_glyphs.dart';
import '../../ui/widgets/app_scaffold.dart';
import '../overview/overview_page.dart';

class HomeShell extends StatefulWidget {
  const HomeShell({
    super.key,
    required this.repository,
    required this.themeController,
    this.powerAnalysisBuilder,
    this.chargingAnalysisBuilder,
    this.currentAdjustBuilder,
    this.historyBuilder,
    this.settingsBuilder,
  });

  final AltocumulusRepository repository;
  final AppThemeController themeController;
  final WidgetBuilder? powerAnalysisBuilder;
  final WidgetBuilder? chargingAnalysisBuilder;
  final WidgetBuilder? currentAdjustBuilder;
  final WidgetBuilder? historyBuilder;
  final WidgetBuilder? settingsBuilder;

  @override
  State<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends State<HomeShell> {
  static const _destinations = [
    NavigationDockDestination(glyph: AppGlyphs.overview, label: '概览'),
    NavigationDockDestination(glyph: AppGlyphs.history, label: '历史'),
    NavigationDockDestination(glyph: AppGlyphs.settings, label: '设置'),
  ];

  final _pages = PageController(keepPage: false);
  int _selectedIndex = 0;
  int? _sourceIndex;
  int? _pendingIndex;
  List<int>? _tabOrder;
  int _transitionGeneration = 0;

  void _selectTab(int index) {
    if (MediaQuery.disableAnimationsOf(context) || !_pages.hasClients) {
      _settleOnTab(index);
      return;
    }
    if (index == _selectedIndex) {
      if (_pendingIndex != null) {
        setState(() => _pendingIndex = null);
      }
      return;
    }
    if (_sourceIndex != null && index != _sourceIndex) {
      setState(() => _pendingIndex = index);
      return;
    }

    _pendingIndex = null;
    final source = _selectedIndex;
    final starting = _sourceIndex == null;
    setState(() {
      _sourceIndex = source;
      _selectedIndex = index;
      if (starting && (source - index).abs() > 1) {
        final adjacent = index > source ? index - 1 : index + 1;
        _tabOrder = List.generate(_destinations.length, (tab) => tab)
          ..[adjacent] = source
          ..[source] = adjacent;
        _pages.jumpToPage(adjacent);
      }
    });

    final slot = _slotOf(index);
    final distance = (slot - (_pages.page ?? slot)).abs();
    if (distance < 0.001) {
      _settleOnTab(index);
      return;
    }
    final duration = fadeTabDuration * distance;
    unawaited(_animateToTab(slot, duration));
  }

  int _slotOf(int tab) => _tabOrder?.indexOf(tab) ?? tab;

  Future<void> _animateToTab(int slot, Duration duration) async {
    final generation = ++_transitionGeneration;
    await _pages.animateToPage(slot, duration: duration, curve: fadeTabCurve);
    if (!mounted || generation != _transitionGeneration) {
      return;
    }
    final pending = _pendingIndex;
    _settleOnTab(_selectedIndex);
    if (pending != null) {
      _selectTab(pending);
    }
  }

  void _settleOnTab(int index) {
    _transitionGeneration++;
    setState(() {
      _sourceIndex = null;
      _pendingIndex = null;
      _tabOrder = null;
      _selectedIndex = index;
      if (_pages.hasClients) {
        _pages.jumpToPage(index);
      }
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (MediaQuery.disableAnimationsOf(context) && _sourceIndex != null) {
      _settleOnTab(_pendingIndex ?? _selectedIndex);
    }
  }

  @override
  void dispose() {
    _pages.dispose();
    super.dispose();
  }

  void _pushIfAvailable(WidgetBuilder? builder, String fallbackTitle) {
    final target =
        builder ??
        (_) => AppScaffold(
          title: Text(fallbackTitle),
          body: const Center(child: Text('功能即将就绪')),
        );
    unawaited(Navigator.of(context).push(buildAppPageRoute(builder: target)));
  }

  @override
  Widget build(BuildContext context) {
    final dockInset = NavigationDock.insetOf(context);
    final theme = Theme.of(context);
    final dockColors = ColorScheme.fromSeed(
      seedColor: const Color(0xFF808080),
      brightness: theme.colorScheme.brightness,
      style: ColorStyle.monochrome,
    );

    return PopGuard(
      onPop: (_) async {
        if (_selectedIndex != 0 || _sourceIndex != null) {
          _selectTab(0);
          return false;
        }
        await widget.repository.exitAppExcludeFromRecents();
        return false;
      },
      child: Stack(
        fit: StackFit.expand,
        children: [
          BottomInsetScope(
            inset: dockInset,
            child: PageView.builder(
              controller: _pages,
              physics: const NeverScrollableScrollPhysics(),
              itemCount: _destinations.length,
              findChildIndexCallback: (key) =>
                  _slotOf((key as ValueKey<int>).value),
              itemBuilder: (context, slot) {
                final index = _tabOrder?[slot] ?? slot;
                final isActive = index == _selectedIndex;
                final switching = _sourceIndex != null;
                return _FadeTabPage(
                  key: ValueKey(index),
                  pages: _pages,
                  slot: slot,
                  snapshot: switching && (isActive || index == _sourceIndex),
                  child: KeepScope(
                    child: PageActivityScope(
                      isActive: isActive,
                      child: TickerMode(
                        enabled: isActive,
                        child: ExcludeFocus(
                          excluding: !isActive || switching,
                          child: ExcludeSemantics(
                            excluding: !isActive,
                            child: IgnorePointer(
                              ignoring: !isActive || switching,
                              child: _buildTab(context, index),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                );
              },
            ),
          ),
          Positioned(
            left: 0,
            right: 0,
            bottom: 0,
            child: MediaQuery.removePadding(
              context: context,
              removeTop: true,
              removeLeft: true,
              removeRight: true,
              child: Align(
                alignment: Alignment.bottomCenter,
                child: BarItemPresence.held(
                  child: Theme(
                    data: theme.copyWith(colorScheme: dockColors),
                    child: NavigationDock(
                      destinations: _destinations,
                      selectedIndex: _pendingIndex ?? _selectedIndex,
                      onSelected: _selectTab,
                    ),
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildTab(BuildContext context, int index) => switch (index) {
    0 => OverviewPage(
      repository: widget.repository,
      onOpenPowerAnalysis: () =>
          _pushIfAvailable(widget.powerAnalysisBuilder, '耗电分析'),
      onOpenChargingAnalysis: () =>
          _pushIfAvailable(widget.chargingAnalysisBuilder, '充电分析'),
      onOpenCurrentAdjust: () =>
          _pushIfAvailable(widget.currentAdjustBuilder, '电流调整'),
    ),
    1 =>
      widget.historyBuilder?.call(context) ??
          const AppScaffold(
            title: Text('历史'),
            showBackButton: false,
            body: Center(child: Text('历史记录')),
          ),
    2 =>
      widget.settingsBuilder?.call(context) ??
          const AppScaffold(
            title: Text('设置'),
            showBackButton: false,
            body: Center(child: Text('设置')),
          ),
    _ => throw RangeError.index(index, _destinations),
  };
}

class _FadeTabPage extends StatefulWidget {
  const _FadeTabPage({
    super.key,
    required this.pages,
    required this.slot,
    required this.snapshot,
    required this.child,
  });

  final PageController pages;
  final int slot;
  final bool snapshot;
  final Widget child;

  @override
  State<_FadeTabPage> createState() => _FadeTabPageState();
}

class _FadeTabPageState extends State<_FadeTabPage> {
  final _snapshot = SnapshotController();

  @override
  void dispose() {
    _snapshot.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    _snapshot.allowSnapshotting = widget.snapshot;
    final direction = Directionality.of(context) == TextDirection.ltr ? 1 : -1;
    return AnimatedBuilder(
      animation: widget.pages,
      builder: (_, child) {
        final position = widget.pages.position;
        final delta =
            position.hasViewportDimension && position.viewportDimension > 0
            ? widget.slot - position.pixels / position.viewportDimension
            : 0.0;
        final opacity = (1 - delta.abs()).clamp(0.0, 1.0);
        return FractionalTranslation(
          translation: Offset(opacity > 0 ? -delta * direction : 0, 0),
          child: Opacity(opacity: opacity, child: child),
        );
      },
      child: SnapshotWidget(
        controller: _snapshot,
        mode: SnapshotMode.permissive,
        autoresize: true,
        child: LiquidGlassHost(
          enabled: LiquidGlassScope.of(context),
          child: widget.child,
        ),
      ),
    );
  }
}
