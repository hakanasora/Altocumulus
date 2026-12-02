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
    this.headerMode,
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
  final Object? headerMode;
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

  static final Listenable _idleHeader = Listenable.merge(const []);

  @override
  Widget build(BuildContext context) {
    final colorScheme = context.colorScheme;
    final isCompact = ScaffoldSurface.of(context).isCompact;
    final surfaceColor =
        backgroundColor ?? SurfaceLevel.page.colorOf(colorScheme);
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
    final button = leading ?? backButton;

    return PrismScaffold(
      backgroundColor: surfaceColor,
      resizeToAvoidBottomInset: resizeToAvoidBottomInset,
      headerListenable: headerListenable,
      headerBuilder: headerBuilder,
      foot: foot,
      footHidden: footHidden,
      footInset: footInset,
      footActions: footActions,
      bar: ScaffoldBar(
        isCompact: isCompact,
        backgroundColor: surfaceColor,
        listenable: headerListenable ?? _idleHeader,
        loading: loading ?? _idleLoading,
        builder: (context) {
          final titleStyle = isCompact || hasBack
              ? AppTextStyle.headline
              : AppTextStyle.pageTitle;
          final titleContent = _transition(
            context,
            title,
            AlignmentDirectional.centerStart,
          );
          final actionsContent = _buildActions();
          return TonalButtonTheme(
            glass: useGlass,
            child: AppBar(
              clipBehavior: Clip.none,
              toolbarHeight: isCompact ? sheetToolbarHeight : null,
              leading: button == null
                  ? null
                  : Center(
                      child: isPageActive
                          ? BarItemPresence(child: ElasticPress(child: button))
                          : ElasticPress(child: button),
                    ),
              title: isPageActive
                  ? BarItemPresence.title(child: titleContent)
                  : titleContent,
              titleSpacing: button == null ? null : 0,
              titleTextStyle: titleStyle.of(context),
              centerTitle: centerTitle,
              actions: actionsContent.isEmpty
                  ? const []
                  : [
                      if (isPageActive)
                        BarItemPresence(
                          child: _transition(
                            context,
                            Row(
                              mainAxisSize: MainAxisSize.min,
                              children: actionsContent,
                            ),
                            AlignmentDirectional.centerEnd,
                          ),
                        )
                      else
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: actionsContent,
                        ),
                    ],
            ),
          );
        },
      ),
      body: body,
    );
  }

  List<Widget> _buildActions() {
    if (actions.isEmpty) return const [];
    final groupedCount = actions.length >= 2 ? 2 : 0;
    return genActions([
      if (groupedCount != 0)
        TonalButtonGroup(
          children: [
            for (final item in actions.take(groupedCount))
              AppBarActionButton(data: item),
          ],
        ),
      for (final item in actions.skip(groupedCount))
        ElasticPress(child: AppBarActionButton(data: item)),
    ], edge: AppBarActionEdge.container);
  }

  Widget _transition(
    BuildContext context,
    Widget child,
    AlignmentGeometry alignment,
  ) {
    if (headerMode == null) return child;
    return AnimatedSwitcher(
      duration: context.motionDuration(const Duration(milliseconds: 220)),
      switchInCurve: const Interval(0.30, 1, curve: Curves.easeOutCubic),
      switchOutCurve: const Interval(0.70, 1, curve: Curves.easeInCubic),
      layoutBuilder: (current, previous) => Stack(
        alignment: alignment,
        clipBehavior: Clip.none,
        children: [
          for (final widget in previous)
            ExcludeFocus(
              child: ExcludeSemantics(child: IgnorePointer(child: widget)),
            ),
          ?current,
        ],
      ),
      transitionBuilder: (child, animation) => FadeTransition(
        opacity: animation,
        child: SlideTransition(
          position: animation.drive(
            Tween(begin: const Offset(0, -0.15), end: Offset.zero),
          ),
          child: child,
        ),
      ),
      child: KeyedSubtree(key: ValueKey(headerMode), child: child),
    );
  }
}
