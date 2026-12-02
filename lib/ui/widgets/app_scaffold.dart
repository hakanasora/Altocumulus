import 'dart:ui' show ImageFilter;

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
    return ToolbarItemTransition(
      alignment: AlignmentDirectional.centerEnd,
      child: hasActions
          ? Padding(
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
          : null,
    );
  }
}

class ToolbarItemTransition extends StatelessWidget {
  const ToolbarItemTransition({
    super.key,
    required this.alignment,
    required this.child,
  });

  final AlignmentGeometry alignment;
  final Widget? child;

  // BarItemPresence animates with the CardPageRoute. Match its spring for
  // toolbar items shown by a selection change on the same route.
  static const _duration = Duration(milliseconds: 416);
  static final _spring = SpringCurve(
    SpringDescription.withDurationAndBounce(duration: _duration, bounce: 0.25),
    seconds: _duration.inMilliseconds / Duration.millisecondsPerSecond,
  );

  @override
  Widget build(BuildContext context) {
    final child = this.child;
    final blurs =
        LiquidGlassScope.of(context) &&
        LiquidGlassScope.qualityOf(context) == LiquidGlassQuality.ultra;
    return AnimatedSwitcher(
      duration: context.motionDuration(_duration),
      switchInCurve: _spring,
      switchOutCurve: _spring,
      layoutBuilder: (current, outgoing) => current == null && outgoing.isEmpty
          ? const SizedBox.shrink()
          : Stack(
              alignment: alignment,
              clipBehavior: Clip.none,
              children: [
                for (final item in outgoing)
                  ExcludeFocus(
                    child: ExcludeSemantics(child: IgnorePointer(child: item)),
                  ),
                ?current,
              ],
            ),
      transitionBuilder: (item, animation) => AnimatedBuilder(
        animation: animation,
        child: item,
        builder: (context, child) {
          final progress = clampDouble(animation.value, 0, 1);
          final sigma = blurs ? 10 * (1 - progress) : 0.0;
          return Align(
            alignment: alignment,
            widthFactor: Curves.easeOut.transform(progress),
            heightFactor: 1,
            child: Opacity(
              opacity: progress,
              child: Transform.scale(
                scale: 1.2 - 0.2 * animation.value,
                child: ImageFiltered(
                  enabled: sigma > 0,
                  imageFilter: ImageFilter.blur(sigmaX: sigma, sigmaY: sigma),
                  child: child!,
                ),
              ),
            ),
          );
        },
      ),
      child: child == null
          ? null
          : KeyedSubtree(key: const ValueKey(true), child: child),
    );
  }
}
