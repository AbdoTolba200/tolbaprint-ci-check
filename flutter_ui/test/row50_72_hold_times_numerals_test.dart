import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/arrival_hold.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/arrival_hold_section.dart';

/// Row 50.72: a hold's clock times follow the numeral choice, like every other number in the app.
///
/// The defect: holdClock formatted the hour and minute itself with padLeft, so "held until 09:30",
/// "condition met at 09:30" and "sent at 09:31" printed Western digits even when the person had chosen
/// Hindi numerals - the one place the app shows a time, and the one place the numeral rule was broken.
/// holdClock now delegates to formatTime, the app's single time format.
///
/// Every assertion reads rendered text. What must turn these red: formatting the digits inside
/// holdClock again; ignoring the style passed to the tile; or passing the style on one of the three
/// time labels and not the others.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  final t0 = DateTime.utc(2026, 12, 12, 9, 30);

  ArrivalHold timeHold() => ArrivalHold(
        id: 'hold-t',
        condition: HoldCondition.time(t0),
        createdAt: t0.subtract(const Duration(minutes: 5)),
        timeout: const Duration(hours: 5),
      );

  Future<void> pump(WidgetTester t, Widget child) async {
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      home: Scaffold(body: SingleChildScrollView(child: child)),
    ));
    await t.pumpAndSettle();
  }

  test('holdClock is the app time format, in both styles', () {
    // The rule the tile now follows, stated once: same function, two styles.
    expect(holdClock(t0), '09:30');
    expect(holdClock(t0, NumeralStyle.western), formatTime(t0, NumeralStyle.western));
    expect(holdClock(t0, NumeralStyle.hindi), formatTime(t0, NumeralStyle.hindi));
    expect(holdClock(t0, NumeralStyle.hindi), '٠٩:٣٠');
  });

  testWidgets('the held-until time reads in Hindi digits when that is the choice', (t) async {
    final hold = timeHold();
    await pump(
      t,
      HeldJobTile(hold: hold, localeName: 'ar', numerals: NumeralStyle.hindi),
    );

    expect(find.textContaining('٠٩:٣٠'), findsOneWidget);
    expect(find.textContaining('09:30'), findsNothing,
        reason: 'the Western digits are the defect this row removes');
  });

  testWidgets('each of the three time lines reads in Hindi digits, named by its own wording', (t) async {
    // 09:30 legitimately appears twice - the time the hold waited for and the time it was met are the same
    // instant here - so counting a bare time proves nothing. Each line is asserted through the file's own
    // string instead: a duplicate line, or a sent line given the met timestamp, fails this and passed a count.
    final hold = timeHold();
    hold.onSignal(const HoldSignal.time(), t0);
    hold.markSent(DateTime.utc(2026, 12, 12, 9, 31));

    await pump(
      t,
      HeldJobTile(hold: hold, localeName: 'ar', numerals: NumeralStyle.hindi),
    );

    // textContaining, not text: HeldJobTile puts the FIRST line in its own Text and joins the rest into
    // one subtitle Text (arrival_hold_section.dart:270-272), so only the first line can be found by exact
    // text. Each sentence is still unique, so a duplicate line or a swapped timestamp fails here.
    expect(find.textContaining(holdText('ar', 'heldTime', '٠٩:٣٠')), findsOneWidget,
        reason: 'the time it was held until');
    expect(find.textContaining(holdText('ar', 'metAt', '٠٩:٣٠')), findsOneWidget,
        reason: 'the time the condition was met');
    expect(find.textContaining(holdText('ar', 'sentAt', '٠٩:٣١')), findsOneWidget,
        reason: 'the time it was sent, from markSent\'s own log entry');
    expect(find.textContaining('09:3'), findsNothing);
  });

  testWidgets('the Western choice is unchanged', (t) async {
    final hold = timeHold();
    await pump(t, HeldJobTile(hold: hold, localeName: 'ar'));

    expect(find.textContaining('09:30'), findsOneWidget);
    expect(find.textContaining('٠٩:٣٠'), findsNothing);
  });

  testWidgets('the section carries the style to the tile', (t) async {
    final hold = timeHold();
    await pump(
      t,
      ArrivalHoldSection(
        holds: [hold],
        localeName: 'ar',
        numerals: NumeralStyle.hindi,
      ),
    );

    expect(find.textContaining('٠٩:٣٠'), findsOneWidget);
  });
}
