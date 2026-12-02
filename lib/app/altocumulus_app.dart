import 'dart:async';

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:prism_ui/prism_ui.dart';

import '../bridge/altocumulus_repository.dart';
import '../l10n/app_ui_localizations.dart';
import '../views/analysis/charging_process_page.dart';
import '../views/analysis/power_consumption_page.dart';
import '../views/history/history_page.dart';
import '../views/home/home_shell.dart';
import '../views/settings/current_adjust_page.dart';
import '../views/settings/settings_page.dart';
import 'app_theme.dart';
import 'precise_current_scope.dart';

class AltocumulusApp extends StatefulWidget {
  const AltocumulusApp({
    super.key,
    required this.repository,
    this.themeController,
    this.powerAnalysisBuilder,
    this.chargingAnalysisBuilder,
    this.currentAdjustBuilder,
    this.historyBuilder,
    this.settingsBuilder,
  });

  final AltocumulusRepository repository;
  final AppThemeController? themeController;
  final WidgetBuilder? powerAnalysisBuilder;
  final WidgetBuilder? chargingAnalysisBuilder;
  final WidgetBuilder? currentAdjustBuilder;
  final WidgetBuilder? historyBuilder;
  final WidgetBuilder? settingsBuilder;

  @override
  State<AltocumulusApp> createState() => _AltocumulusAppState();
}

class _AltocumulusAppState extends State<AltocumulusApp> {
  late final AppThemeController _themeController;
  late final bool _ownsThemeController;
  bool? _preciseCurrent;
  late final ThemeData _lightTheme = buildAppTheme(Brightness.light);
  late final ThemeData _darkTheme = buildAppTheme(Brightness.dark);

  @override
  void initState() {
    super.initState();
    _ownsThemeController = widget.themeController == null;
    _themeController = widget.themeController ?? AppThemeController();
    unawaited(_syncSettings());
  }

  Future<void> _syncSettings() async {
    try {
      final settings = await widget.repository.getSettings();
      if (!mounted) {
        return;
      }
      if (_preciseCurrent == null) {
        _updatePreciseCurrent(settings.preciseCurrent);
      }
      _themeController.syncFromSettings(settings);
    } catch (_) {
      // Keep display defaults when the host bridge is unavailable.
    }
  }

  void _updatePreciseCurrent(bool enabled) {
    if (mounted && _preciseCurrent != enabled) {
      setState(() => _preciseCurrent = enabled);
    }
  }

  @override
  void dispose() {
    if (_ownsThemeController) {
      _themeController.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: _themeController,
      builder: (context, _) => PrismApp(
        title: 'Altocumulus',
        theme: _lightTheme,
        darkTheme: _darkTheme,
        themeMode: _themeController.themeMode,
        locale: const Locale('zh', 'CN'),
        supportedLocales: const [Locale('zh', 'CN'), Locale('en', 'US')],
        localizationsDelegates: const [
          AppUiLocalizations.delegate,
          GlobalWidgetsLocalizations.delegate,
        ],
        liquidGlass: _themeController.liquidGlassMode.quality,
        builder: (context, child) {
          final size = MediaQuery.sizeOf(context);
          return ViewScope(
            size: size,
            isMobile: size.width < 600,
            child: AnnotatedRegion<SystemUiOverlayStyle>(
              value: SystemUiOverlayStyle(
                systemNavigationBarColor: const Color(0x00000000),
                systemNavigationBarContrastEnforced: false,
                systemNavigationBarIconBrightness:
                    context.colorScheme.brightness == Brightness.dark
                    ? Brightness.light
                    : Brightness.dark,
              ),
              child: PreciseCurrentScope(
                enabled: _preciseCurrent,
                child: child!,
              ),
            ),
          );
        },
        home: HomeShell(
          repository: widget.repository,
          themeController: _themeController,
          powerAnalysisBuilder:
              widget.powerAnalysisBuilder ??
              (_) => PowerConsumptionPage(repository: widget.repository),
          chargingAnalysisBuilder:
              widget.chargingAnalysisBuilder ??
              (_) => ChargingProcessPage(repository: widget.repository),
          currentAdjustBuilder:
              widget.currentAdjustBuilder ??
              (_) => CurrentAdjustPage(repository: widget.repository),
          historyBuilder:
              widget.historyBuilder ??
              (_) => HistoryPage(repository: widget.repository),
          settingsBuilder:
              widget.settingsBuilder ??
              (_) => SettingsPage(
                repository: widget.repository,
                themeController: _themeController,
                onPreciseCurrentChanged: _updatePreciseCurrent,
              ),
        ),
      ),
    );
  }
}
