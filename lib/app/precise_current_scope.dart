import 'package:flutter/widgets.dart';

class PreciseCurrentScope extends InheritedWidget {
  const PreciseCurrentScope({
    super.key,
    required this.enabled,
    required super.child,
  });

  final bool? enabled;

  static bool of(BuildContext context, {bool fallback = true}) =>
      context
          .dependOnInheritedWidgetOfExactType<PreciseCurrentScope>()
          ?.enabled ??
      fallback;

  @override
  bool updateShouldNotify(PreciseCurrentScope oldWidget) =>
      enabled != oldWidget.enabled;
}
