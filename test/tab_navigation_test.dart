import 'package:altocumulus/app/altocumulus_app.dart';
import 'package:altocumulus/views/home/home_shell.dart';
import 'package:altocumulus/views/overview/overview_page.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/prism_ui.dart';

import 'navigation_and_overview_test.dart' show FakeAltocumulusRepository;

double _tabOpacity(WidgetTester tester, Finder page) => tester
    .widget<Opacity>(
      find
          .ancestor(
            of: page,
            matching: find.byWidgetPredicate(
              (widget) => widget is Opacity && widget.child is SnapshotWidget,
            ),
          )
          .first,
    )
    .opacity;

Future<void> _tapTab(WidgetTester tester, String label) =>
    tester.tapAt(tester.getCenter(find.text(label).first));

void main() {
  testWidgets('dock uses neutral selection colors in both app themes', (
    tester,
  ) async {
    final dispatcher = tester.binding.platformDispatcher;
    addTearDown(dispatcher.clearPlatformBrightnessTestValue);
    dispatcher.platformBrightnessTestValue = Brightness.light;
    await tester.pumpWidget(
      AltocumulusApp(repository: FakeAltocumulusRepository()),
    );
    await tester.pumpAndSettle();

    final dock = find.byType(NavigationDock);
    for (final brightness in Brightness.values) {
      dispatcher.platformBrightnessTestValue = brightness;
      await tester.pumpAndSettle();

      final colors = Theme.of(tester.element(dock)).colorScheme;
      expect(colors.brightness, brightness);
      for (final color in [
        colors.primary,
        colors.secondary,
        colors.onSurfaceVariant,
      ]) {
        expect(color.r, closeTo(color.g, 0.005));
        expect(color.g, closeTo(color.b, 0.005));
      }
      final appColors = Theme.of(
        tester.element(find.byType(HomeShell)),
      ).colorScheme;
      expect(appColors.primary, isNot(colors.primary));

      for (final (index, label) in ['概览', '历史', '设置'].indexed) {
        final dockLabel = find.descendant(of: dock, matching: find.text(label));
        await tester.tapAt(tester.getCenter(dockLabel.first));
        await tester.pumpAndSettle();
        expect(tester.widget<NavigationDock>(dock).selectedIndex, index);
      }
    }
  });

  testWidgets('cross-tab fade stays in place and never mounts the middle tab', (
    tester,
  ) async {
    final history = GlobalKey();
    final settings = GlobalKey();
    final overviewPage = find.byType(OverviewPage);
    final settingsPage = find.byKey(settings);

    await tester.pumpWidget(
      AltocumulusApp(
        repository: FakeAltocumulusRepository(),
        historyBuilder: (_) => SizedBox.expand(key: history),
        settingsBuilder: (_) => SizedBox.expand(key: settings),
      ),
    );
    await tester.pumpAndSettle();
    final restingPosition = tester.getTopLeft(overviewPage);

    await _tapTab(tester, '设置');
    await tester.pump();
    await tester.pump(fadeTabDuration * 0.5);

    expect(history.currentContext, isNull);
    expect(tester.getTopLeft(overviewPage), restingPosition);
    expect(tester.getTopLeft(settingsPage), restingPosition);
    expect(_tabOpacity(tester, overviewPage), closeTo(0.5, 0.01));
    expect(_tabOpacity(tester, settingsPage), closeTo(0.5, 0.01));

    await _tapTab(tester, '概览');
    await tester.pump();

    expect(_tabOpacity(tester, overviewPage), closeTo(0.5, 0.01));
    expect(_tabOpacity(tester, settingsPage), closeTo(0.5, 0.01));
    await tester.pumpAndSettle();

    expect(_tabOpacity(tester, overviewPage), 1);
    expect(overviewPage.hitTestable(), findsOneWidget);
    expect(history.currentContext, isNull);
    expect(tester.takeException(), isNull);
  });

  testWidgets('rapid tab changes keep the latest request and scroll offset', (
    tester,
  ) async {
    final settings = GlobalKey();
    final scroll = ScrollController();
    addTearDown(scroll.dispose);

    await tester.pumpWidget(
      AltocumulusApp(
        repository: FakeAltocumulusRepository(),
        historyBuilder: (_) => const Center(child: Text('History content')),
        settingsBuilder: (_) => ListView(
          key: settings,
          controller: scroll,
          children: const [SizedBox(height: 1200)],
        ),
      ),
    );
    await tester.pumpAndSettle();

    await _tapTab(tester, '设置');
    await tester.pumpAndSettle();
    scroll.jumpTo(360);
    await tester.pump();

    await _tapTab(tester, '概览');
    await tester.pump();
    await tester.pump(fadeTabDuration * 0.25);
    await _tapTab(tester, '历史');
    await tester.pump();
    await _tapTab(tester, '概览');
    await tester.pumpAndSettle();
    expect(find.byType(OverviewPage).hitTestable(), findsOneWidget);
    expect(find.text('History content'), findsNothing);

    await _tapTab(tester, '设置');
    await tester.pump();
    await tester.pump(fadeTabDuration * 0.25);
    await _tapTab(tester, '历史');
    await tester.pumpAndSettle();

    expect(find.text('History content').hitTestable(), findsOneWidget);
    expect(find.byKey(settings).hitTestable(), findsNothing);

    await _tapTab(tester, '设置');
    await tester.pumpAndSettle();

    expect(scroll.offset, 360);
    expect(tester.takeException(), isNull);
  });

  testWidgets('reduced motion settles an in-flight cross-tab jump', (
    tester,
  ) async {
    final dispatcher = tester.binding.platformDispatcher;
    addTearDown(dispatcher.clearAccessibilityFeaturesTestValue);
    final settings = GlobalKey();
    final settingsPage = find.byKey(settings);

    await tester.pumpWidget(
      AltocumulusApp(
        repository: FakeAltocumulusRepository(),
        settingsBuilder: (_) => SizedBox.expand(key: settings),
      ),
    );
    await tester.pumpAndSettle();
    await _tapTab(tester, '设置');
    await tester.pump();
    await tester.pump(fadeTabDuration * 0.25);

    expect(_tabOpacity(tester, settingsPage), lessThan(0.5));
    dispatcher.accessibilityFeaturesTestValue = const FakeAccessibilityFeatures(
      disableAnimations: true,
    );
    await tester.pump();

    expect(_tabOpacity(tester, settingsPage), 1);
    await _tapTab(tester, '概览');
    await tester.pump();

    expect(_tabOpacity(tester, find.byType(OverviewPage)), 1);
    expect(tester.takeException(), isNull);
  });
}
