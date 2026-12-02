import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

class AppScaffold extends StatelessWidget {
  const AppScaffold({
    super.key,
    required this.title,
    required this.body,
    this.leading,
    this.showBackButton = true,
    this.onBack,
    this.actions = const [],
    this.loading,
    this.headerListenable,
    this.headerBuilder,
    this.foot,
    this.footHidden = false,
    this.footInset = 0,
    this.footActions,
    this.backgroundColor,
    this.centerTitle = false,
    this.resizeToAvoidBottomInset = true,
  });

  final Widget title;
  final Widget body;
  final Widget? leading;
  final bool showBackButton;
  final VoidCallback? onBack;
  final List<IconButtonData> actions;
  final ValueListenable<bool>? loading;
  final Listenable? headerListenable;
  final WidgetBuilder? headerBuilder;
  final Widget? foot;
  final bool footHidden;
  final double footInset;
  final Widget? footActions;
  final Color? backgroundColor;
  final bool centerTitle;
  final bool resizeToAvoidBottomInset;

  static final ValueListenable<bool> _idleLoading = ValueNotifier<bool>(false);

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final isCompact = ViewScope.isMobileOf(context);
    final useGlass = LiquidGlassScope.of(context);
    final isPageActive = PageActivityScope.isActiveOf(context);
    final hasBack =
        leading == null && showBackButton && Navigator.of(context).canPop();
    final backButton = hasBack
        ? AppBarActionButton(
            data: IconButtonData(
              glyph: Glyphs.backFor(defaultTargetPlatform),
              tooltip: UiLocalizations.of(context).back,
              onPressed: onBack ?? () => Navigator.of(context).maybePop(),
            ),
          )
        : null;
    final effectiveLeading =
        leading ??
        (backButton == null
            ? null
            : (isPageActive
                  ? BarItemPresence(child: backButton)
                  : backButton));

    return PrismScaffold(
      backgroundColor: backgroundColor ?? colorScheme.surfaceContainerLow,
      resizeToAvoidBottomInset: resizeToAvoidBottomInset,
      headerListenable: headerListenable,
      headerBuilder: headerBuilder,
      foot: foot,
      footHidden: footHidden,
      footInset: footInset,
      footActions: footActions,
      bar: ScaffoldBar(
        isCompact: isCompact,
        listenable: headerListenable ?? Listenable.merge(const []),
        loading: loading ?? _idleLoading,
        builder: (context) => TonalButtonTheme(
          glass: useGlass,
          child: AppBar(
            leading: effectiveLeading,
            title: title,
            centerTitle: centerTitle,
            actions: _buildActions(actions, useGlass, liftPresence: isPageActive),
          ),
        ),
      ),
      body: body,
    );
  }

  List<Widget> _buildActions(
    List<IconButtonData> items,
    bool useGlass, {
    required bool liftPresence,
  }) {
    if (items.isEmpty) {
      return const [];
    }
    final Widget child;
    if (items.length == 1) {
      child = AppBarActionButton(data: items.first);
    } else {
      final group = TonalButtonGroup(
        children: [for (final item in items) AppBarActionButton(data: item)],
      );
      child = useGlass ? LiquidGlassGroup(child: group) : group;
    }
    return [liftPresence ? BarItemPresence(child: child) : child];
  }
}
