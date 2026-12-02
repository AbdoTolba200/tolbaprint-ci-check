import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:tolbaprint_flutter_ui/src/widgets/banner.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/empty_state.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/ink_bar.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/metric_card.dart';

Widget _h(Widget child, {double scale = 1, TextDirection dir = TextDirection.ltr}) =>
    MaterialApp(
      home: Directionality(
        textDirection: dir,
        child: MediaQuery(
          data: MediaQueryData(textScaler: TextScaler.linear(scale)),
          child: Scaffold(body: child),
        ),
      ),
    );

void main() {
  testWidgets('InkBar exposes label and value to screen readers', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(const InkBar(
      label: 'Black',
      color: Colors.black,
      level: 42,
    )));
    expect(
      t.getSemantics(find.bySemanticsLabel('Black')),
      matchesSemantics(label: 'Black', value: '42%'),
    );
    h.dispose();
  });

  testWidgets('InkBar not reported reads the note, never a percent', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(const InkBar.notReported(
      label: 'Cyan',
      note: 'Not reported',
    )));
    final node = t.getSemantics(find.bySemanticsLabel('Cyan'));
    expect(node.value, 'Not reported');
    expect(node.value.contains('%'), isFalse);
    h.dispose();
  });

  testWidgets('InkBar does not overflow at 1.6x text scale in RTL', (t) async {
    await t.pumpWidget(_h(
      const SizedBox(
        width: 320,
        child: InkBar.unknown(label: 'سيان', note: 'غير معروف'),
      ),
      scale: 1.6,
      dir: TextDirection.rtl,
    ));
    expect(t.takeException(), isNull);
  });

  testWidgets('warning banner is a live region, info is not', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(const Column(children: [
      InlineBanner(variant: InlineBannerVariant.warning, message: 'Low paper'),
      InlineBanner(variant: InlineBannerVariant.info, message: 'FYI note'),
    ])));
    final warn = t.getSemantics(find.text('Low paper'));
    final info = t.getSemantics(find.text('FYI note'));
    expect(warn.flagsCollection.isLiveRegion, isTrue);
    expect(info.flagsCollection.isLiveRegion, isFalse);
    h.dispose();
  });

  testWidgets('EmptyState title is a header', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(const EmptyState(
      icon: Icons.print_outlined,
      title: 'No printers yet',
    )));
    expect(
      t.getSemantics(find.text('No printers yet')).flagsCollection.isHeader,
      isTrue,
    );
    h.dispose();
  });

  testWidgets('MetricCard merges value and label into one node', (t) async {
    final h = t.ensureSemantics();
    await t.pumpWidget(_h(const MetricCard(
      label: 'Online printers',
      value: '3',
      icon: Icons.print,
    )));
    final node = t.getSemantics(find.byType(MetricCard));
    expect(node.label, contains('3'));
    expect(node.label, contains('Online printers'));
    h.dispose();
  });
}
