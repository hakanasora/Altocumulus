import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:prism_ui/icons/icons.dart';
import 'package:prism_ui/prism_ui.dart';

class _TestUiLocalizations extends UiLocalizations {
  _TestUiLocalizations();

  @override
  String get back => '返回';
  @override
  String get cancel => '取消';
  @override
  String get clearSearch => '清除';
  @override
  String get close => '关闭';
  @override
  String get copy => '复制';
  @override
  String get cut => '剪切';
  @override
  String get dialog => '对话框';
  @override
  String get hidePassword => '隐藏';
  @override
  String get more => '更多';
  @override
  String get noSearchResults => '无结果';
  @override
  String get paste => '粘贴';
  @override
  String get reset => '重置';
  @override
  String get search => '搜索';
  @override
  String get select => '选择';
  @override
  String get selectAll => '全选';
  @override
  String get showLess => '收起';
  @override
  String get showMore => '展开';
  @override
  String get showPassword => '显示';
  @override
  String get sort => '排序';
  @override
  String get submit => '提交';
}

class _TestUiLocalizationsDelegate
    extends LocalizationsDelegate<UiLocalizations> {
  const _TestUiLocalizationsDelegate();

  @override
  bool isSupported(Locale locale) => true;

  @override
  Future<UiLocalizations> load(Locale locale) async => _TestUiLocalizations();

  @override
  bool shouldReload(_TestUiLocalizationsDelegate old) => false;
}

void main() {
  testWidgets(
    '1s telemetry update does not rebuild NavigationDock/AppBar or trigger glass capture when idle',
    (tester) async {
      final counter = ValueNotifier<int>(0);
      addTearDown(counter.dispose);

      var dockBuilds = 0;
      var barBuilds = 0;

      await tester.pumpWidget(
        PrismApp(
          theme: ThemeData(
            colorScheme: ColorScheme.fromSeed(
              seedColor: const Color(0xFF007AFF),
              style: ColorStyle.vivid,
            ),
          ),
          localizationsDelegates: const [_TestUiLocalizationsDelegate()],
          liquidGlass: LiquidGlassQuality.ultra,
          builder: (context, child) => ViewScope(
            size: MediaQuery.sizeOf(context),
            isMobile: true,
            child: child!,
          ),
          home: PrismScaffold(
            bar: PreferredSize(
              preferredSize: const Size.fromHeight(pageToolbarHeight),
              child: Builder(
                builder: (context) {
                  barBuilds++;
                  return const AppBar(title: Text('Altocumulus'));
                },
              ),
            ),
            body: Center(
              child: RepaintBoundary(
                child: ValueListenableBuilder<int>(
                  valueListenable: counter,
                  builder: (context, value, _) => Text('Power: ${value}mW'),
                ),
              ),
            ),
            foot: Builder(
              builder: (context) {
                dockBuilds++;
                return NavigationDock(
                  destinations: const [
                    NavigationDockDestination(glyph: Glyphs.check, label: '概览'),
                    NavigationDockDestination(glyph: Glyphs.sort, label: '历史'),
                    NavigationDockDestination(glyph: Glyphs.more, label: '设置'),
                  ],
                  selectedIndex: 0,
                  onSelected: (_) {},
                );
              },
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      final initialDockBuilds = dockBuilds;
      final initialBarBuilds = barBuilds;
      final initialSnapshots = LiquidGlassHost.debugLastCapture?.snapshots ?? 0;
      expect(initialSnapshots, greaterThanOrEqualTo(0));
      LiquidGlassHost.debugCaptures = 0;
      LiquidGlassHost.debugLastCapture = null;

      await tester.pump(const Duration(milliseconds: 16));
      expect(LiquidGlassHost.debugCaptures, 0);
      expect(LiquidGlassHost.debugLastCapture, isNull);

      counter.value = 1;
      await tester.pump();
      expect(dockBuilds, initialDockBuilds);
      expect(barBuilds, initialBarBuilds);
      expect(LiquidGlassHost.debugLastCapture?.snapshots ?? 0, 0);
    },
  );
}
