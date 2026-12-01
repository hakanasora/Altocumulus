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
  int _selectedIndex = 0;

  void _pushIfAvailable(WidgetBuilder? builder, String fallbackTitle) {
    final target = builder ??
        (_) => AppScaffold(
          title: Text(fallbackTitle),
          body: const Center(child: Text('功能即将就绪')),
        );
    unawaited(Navigator.of(context).push(buildAppPageRoute(builder: target)));
  }

  @override
  Widget build(BuildContext context) {
    final dockInset = NavigationDock.insetOf(context);
    const destinations = [
      NavigationDockDestination(glyph: AppGlyphs.overview, label: '概览'),
      NavigationDockDestination(glyph: AppGlyphs.history, label: '历史'),
      NavigationDockDestination(glyph: AppGlyphs.settings, label: '设置'),
    ];

    final tabs = [
      OverviewPage(
        repository: widget.repository,
        onOpenPowerAnalysis: () =>
            _pushIfAvailable(widget.powerAnalysisBuilder, '耗电分析'),
        onOpenChargingAnalysis: () =>
            _pushIfAvailable(widget.chargingAnalysisBuilder, '充电分析'),
        onOpenCurrentAdjust: () =>
            _pushIfAvailable(widget.currentAdjustBuilder, '电流调整'),
      ),
      widget.historyBuilder?.call(context) ??
          const AppScaffold(
            title: Text('历史'),
            showBackButton: false,
            body: Center(child: Text('历史记录')),
          ),
      widget.settingsBuilder?.call(context) ??
          const AppScaffold(
            title: Text('设置'),
            showBackButton: false,
            body: Center(child: Text('设置')),
          ),
    ];

    return PopGuard(
      onPop: (_) async {
        if (_selectedIndex != 0) {
          setState(() => _selectedIndex = 0);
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
            child: IndexedStack(
              index: _selectedIndex,
              children: [
                for (var i = 0; i < tabs.length; i++)
                  PageActivityScope(
                    isActive: i == _selectedIndex,
                    child: TickerMode(
                      enabled: i == _selectedIndex,
                      child: ExcludeFocus(
                        excluding: i != _selectedIndex,
                        child: tabs[i],
                      ),
                    ),
                  ),
              ],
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
                  child: NavigationDock(
                    destinations: destinations,
                    selectedIndex: _selectedIndex,
                    onSelected: (index) => setState(() => _selectedIndex = index),
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
