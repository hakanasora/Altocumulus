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
    this.selectionActions = const [],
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
  final List<IconButtonData> selectionActions;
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
          final baseActions = _buildPersistentActions();
          final selectionSlot = _SelectionActionsSlot(
            actions: selectionActions,
            hasTrailingActions: actions.isNotEmpty,
          );
          final trailingEdgeGap =
              actions.isEmpty && selectionActions.isNotEmpty;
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
              title: isPageActive ? BarItemPresence.title(child: title) : title,
              titleSpacing: button == null ? null : 0,
              titleTextStyle: titleStyle.of(context),
              centerTitle: centerTitle,
              actions: actions.isEmpty && selectionActions.isEmpty
                  ? const []
                  : [
                      if (isPageActive)
                        BarItemPresence(child: selectionSlot)
                      else
                        selectionSlot,
                      for (final widget in baseActions)
                        if (isPageActive &&
                            widget is! SizedBox &&
                            widget is! ActionEdgeGap)
                          BarItemPresence(child: widget)
                        else
                          widget,
                      if (trailingEdgeGap)
                        const ActionEdgeGap(AppBarActionEdge.container),
                    ],
            ),
          );
        },
      ),
      body: body,
    );
  }

  List<Widget> _buildPersistentActions() {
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
}

class _SelectionActionsSlot extends StatelessWidget {
  const _SelectionActionsSlot({
    required this.actions,
    required this.hasTrailingActions,
  });

  final List<IconButtonData> actions;
  final bool hasTrailingActions;

  @override
  Widget build(BuildContext context) {
    final groupedCount = actions.length >= 2 ? 2 : 0;
    final hasActions = actions.isNotEmpty;
    return AnimatedSize(
      duration: context.motionDuration(commonDuration),
      curve: Curves.easeOutCubic,
      alignment: AlignmentDirectional.centerEnd,
      clipBehavior: Clip.none,
      child: FadeScaleBox(
        alignment: AlignmentDirectional.centerEnd,
        child: hasActions
            ? Padding(
                key: const ValueKey('selection-actions-active'),
                padding: EdgeInsetsDirectional.only(
                  end: hasTrailingActions ? barButtonGap : 0,
                ),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    if (groupedCount != 0)
                      TonalButtonGroup(
                        children: [
                          for (final item in actions.take(groupedCount))
                            AppBarActionButton(data: item),
                        ],
                      ),
                    for (final item in actions.skip(groupedCount)) ...[
                      if (groupedCount != 0) const SizedBox(width: barButtonGap),
                      ElasticPress(child: AppBarActionButton(data: item)),
                    ],
                  ],
                ),
              )
            : const SizedBox.shrink(key: ValueKey('selection-actions-empty')),
      ),
    );
  }
}
