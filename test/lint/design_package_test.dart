import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

void main() {
  test('lib/ never imports material.dart or cupertino.dart', () {
    final libDir = Directory('lib');
    expect(libDir.existsSync(), isTrue);

    final violations = <String>[];
    final forbidden = RegExp(
      r'''package:flutter/(material|cupertino)\.dart''',
    );

    for (final entity in libDir.listSync(recursive: true)) {
      if (entity is! File || !entity.path.endsWith('.dart')) {
        continue;
      }
      final lines = entity.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        if (forbidden.hasMatch(lines[i])) {
          violations.add('${entity.path}:${i + 1}: ${lines[i].trim()}');
        }
      }
    }

    expect(
      violations,
      isEmpty,
      reason: 'Forbidden Material/Cupertino imports found:\n${violations.join('\n')}',
    );
  });
}
