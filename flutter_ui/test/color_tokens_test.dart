import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/theme/app_theme.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/status_badge.dart';

void main() {
  test('neutral and track tokens keep the exact values they replaced', () {
    expect(TolbaColors.neutral, const Color(0xFF9DB1CE));
    expect(TolbaColors.trackLight, const Color(0xFFEDF2FB));
    expect(TolbaColors.trackDark, const Color(0xFF223455));
  });

  test('StatusBadge unknown dot uses the neutral token', () {
    expect(StatusBadge.dotColor(StatusBadgeVariant.unknown), TolbaColors.neutral);
  });
}
