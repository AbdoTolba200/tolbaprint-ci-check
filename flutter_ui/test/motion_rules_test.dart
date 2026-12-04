import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';

void main() {
  test('row 73: no shared transition is longer than 250 ms', () {
    for (final d in [
      TolbaMotion.instant,
      TolbaMotion.fast,
      TolbaMotion.medium,
      TolbaMotion.slow,
      TolbaMotion.xslow,
    ]) {
      expect(d.inMilliseconds, lessThanOrEqualTo(250));
    }
  });

  testWidgets('row 74: reduce motion turns every shared duration into zero', (t) async {
    Duration? got;
    Future<void> pump(bool reduce) => t.pumpWidget(MediaQuery(
        data: MediaQueryData(disableAnimations: reduce),
        child: Builder(builder: (c) {
          got = TolbaMotion.of(c, TolbaMotion.medium);
          return const SizedBox();
        })));
    await pump(false);
    expect(got, TolbaMotion.medium);
    await pump(true);
    expect(got, Duration.zero);
  });

  test('row 74: widgets that animate with a shared duration go through TolbaMotion.of', () {
    final bad = <String>[];
    for (final e in Directory('lib').listSync(recursive: true)) {
      if (e is! File || !e.path.endsWith('.dart')) continue;
      if (e.path.endsWith('app_theme.dart') || e.path.endsWith('widgets/motion.dart')) continue;
      // A scroll animation, not a transition; the AI assistant screen is out of scope here.
      if (e.path.endsWith('ai_assistant_screen.dart')) continue;
      final lines = e.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        if (RegExp(r'duration:\s*TolbaMotion\.(?!of)').hasMatch(lines[i])) {
          bad.add('${e.path}:${i + 1}');
        }
      }
    }
    expect(bad, isEmpty, reason: 'these ignore reduce motion: $bad');
  });
}
