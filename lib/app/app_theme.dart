import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

import '../bridge/altocumulus_repository.dart';

const Color kAltocumulusSeedColor = Color(0xFF007AFF);

enum LiquidGlassMode {
  none('none', '关闭'),
  standard('standard', '标准'),
  ultra('ultra', '极致');

  const LiquidGlassMode(this.storageValue, this.label);

  final String storageValue;
  final String label;

  LiquidGlassQuality? get quality => switch (this) {
    LiquidGlassMode.none => null,
    LiquidGlassMode.standard => LiquidGlassQuality.standard,
    LiquidGlassMode.ultra => LiquidGlassQuality.ultra,
  };

  static LiquidGlassMode fromStorage(String? raw) => values.firstWhere(
    (mode) => mode.storageValue == raw,
    orElse: () => LiquidGlassMode.ultra,
  );
}

extension ThemeModeStorage on ThemeMode {
  String get storageValue => switch (this) {
    ThemeMode.system => 'system',
    ThemeMode.light => 'light',
    ThemeMode.dark => 'dark',
  };

  String get displayLabel => switch (this) {
    ThemeMode.system => '跟随系统',
    ThemeMode.light => '浅色',
    ThemeMode.dark => '深色',
  };

  static ThemeMode fromStorage(String? raw) => switch (raw) {
    'light' => ThemeMode.light,
    'dark' => ThemeMode.dark,
    _ => ThemeMode.system,
  };
}

ThemeData buildAppTheme(Brightness brightness) {
  final colorScheme = ColorScheme.fromSeed(
    seedColor: kAltocumulusSeedColor,
    brightness: brightness,
    style: ColorStyle.vivid,
  );
  return ThemeData(
    colorScheme: colorScheme,
    fontFamilyFallback: appFontFamilyFallback(
      platform: defaultTargetPlatform,
      locales: [
        const Locale('zh', 'CN'),
        ...WidgetsBinding.instance.platformDispatcher.locales,
      ],
    ),
    elevatedColorScheme: brightness == Brightness.dark
        ? colorScheme.elevated
        : null,
  );
}

abstract final class AppSemanticColors {
  static Color accentBlue(ColorScheme scheme) => scheme.primary;

  static Color accentSecondarySeries(ColorScheme scheme) =>
      scheme.brightness == Brightness.dark
      ? const Color(0xFFE27DB8)
      : const Color(0xFF9A4675);

  static Color cellularGreen(ColorScheme scheme) =>
      scheme.brightness == Brightness.dark
      ? const Color(0xFF48CE79)
      : const Color(0xFF20AA55);

  static Color offlineNeutral(ColorScheme scheme) => scheme.onSurfaceVariant;

  static Color chargingBadgeBg(ColorScheme scheme) => scheme.successContainer;

  static Color chargingBadgeFg(ColorScheme scheme) => scheme.onSuccessContainer;

  static Color dischargingBadgeBg(ColorScheme scheme) =>
      scheme.primaryContainer;

  static Color dischargingBadgeFg(ColorScheme scheme) =>
      scheme.onPrimaryContainer;
}

class AppThemeController extends ChangeNotifier {
  AppThemeController({
    LiquidGlassMode liquidGlassMode = LiquidGlassMode.ultra,
    ThemeMode themeMode = ThemeMode.system,
  }) : _liquidGlassMode = liquidGlassMode,
       _themeMode = themeMode;

  LiquidGlassMode _liquidGlassMode;
  ThemeMode _themeMode;

  LiquidGlassMode get liquidGlassMode => _liquidGlassMode;
  ThemeMode get themeMode => _themeMode;

  Future<void> syncFromRepository(AltocumulusRepository repository) async {
    final settings = await repository.getSettings();
    final nextGlass = LiquidGlassMode.fromStorage(settings.liquidGlassMode);
    final nextTheme = ThemeModeStorage.fromStorage(settings.themeMode);
    if (nextGlass == _liquidGlassMode && nextTheme == _themeMode) {
      return;
    }
    _liquidGlassMode = nextGlass;
    _themeMode = nextTheme;
    notifyListeners();
  }

  void setLiquidGlassMode(
    LiquidGlassMode mode,
    AltocumulusRepository repository,
  ) {
    if (_liquidGlassMode == mode) {
      return;
    }
    _liquidGlassMode = mode;
    notifyListeners();
    unawaited(repository.setLiquidGlassMode(mode.storageValue));
  }

  void setThemeMode(ThemeMode mode, AltocumulusRepository repository) {
    if (_themeMode == mode) {
      return;
    }
    _themeMode = mode;
    notifyListeners();
    unawaited(repository.setThemeMode(mode.storageValue));
  }
}
