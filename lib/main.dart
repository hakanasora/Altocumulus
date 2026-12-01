import 'package:flutter/widgets.dart';
import 'package:prism_ui/prism_ui.dart';

void main() {
  runApp(
    PrismApp(
      title: 'Altocumulus',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF007AFF),
          style: ColorStyle.vivid,
        ),
      ),
      darkTheme: ThemeData(
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF007AFF),
          brightness: Brightness.dark,
          style: ColorStyle.vivid,
        ),
      ),
      liquidGlass: LiquidGlassQuality.ultra,
      builder: (context, child) {
        final size = MediaQuery.sizeOf(context);
        return ViewScope(
          size: size,
          isMobile: size.width < 600,
          child: child!,
        );
      },
      home: const Surface(
        child: Center(
          child: Text('Altocumulus 2.0'),
        ),
      ),
    ),
  );
}
