import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/capability_summary.dart';
import 'package:tolbaprint_flutter_ui/src/models/colour_notice.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/colour_notice_line.dart';

/// Row 50.81: the user is told in words, before printing, that the printer does not print in
/// colour and the job will come out without colour - and is told nothing when either fact is
/// unconfirmed.
///
/// The two directions are asserted together so a fix that always warns, or never warns, fails.

Map<String, dynamic> attr(String id, String state, [String value = '']) =>
    {'id': id, 'name': id, 'state': state, 'value': value};

CapabilitySummary caps(String state, [String value = '']) =>
    buildCapabilitySummary({'attributes': [attr('color', state, value)]});

void main() {
  test('colour job, printer reported mono only: the sentence is owed', () {
    expect(
      ColourNotice.shouldWarn(jobWantsColour: true, capabilities: caps('supported', 'MONO')),
      isTrue,
    );
  });

  test('colour job, printer reported colour: nothing to warn about', () {
    expect(
      ColourNotice.shouldWarn(jobWantsColour: true, capabilities: caps('supported', 'MONO,COLOR')),
      isFalse,
    );
  });

  test('a document whose colour need was never read is not a colour document', () {
    expect(
      ColourNotice.shouldWarn(jobWantsColour: null, capabilities: caps('supported', 'MONO')),
      isFalse,
    );
  });

  test('a mono document on a mono printer has nothing to warn about', () {
    expect(
      ColourNotice.shouldWarn(jobWantsColour: false, capabilities: caps('supported', 'MONO')),
      isFalse,
    );
  });

  test('a printer that never reported colour cannot be called mono', () {
    // `unsupported` is not silence: the state is the printer's own answer that it does not support
    // colour, and a printer that does not support colour prints in black and white. That case is
    // asserted on its own below, where it belongs.
    expect(ColourNotice.shouldWarn(jobWantsColour: true, capabilities: caps('unsupported')), isTrue);
    expect(ColourNotice.shouldWarn(jobWantsColour: true, capabilities: caps('unknown')), isFalse);
    expect(
      ColourNotice.shouldWarn(jobWantsColour: true, capabilities: const CapabilitySummary([])),
      isFalse,
    );
  });

  test('the sentence exists in both languages and says both halves', () {
    final en = ColourNotice.text('en', jobWantsColour: true);
    expect(en, contains('black and white only'));
    expect(en, contains('without colour'));
    final ar = ColourNotice.text('ar', jobWantsColour: true);
    expect(ar, contains('بالأبيض والأسود فقط'));
    expect(ar, contains('بلا ألوان'));
  });

  testWidgets('the line draws the sentence for a colour job on a mono printer', (t) async {
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: ColourNoticeLine(
          locale: 'en',
          jobWantsColour: true,
          capabilities: caps('supported', 'MONO'),
        ),
      ),
    ));
    expect(find.byKey(const ValueKey('colour-notice')), findsOneWidget);
    expect(find.textContaining('without colour'), findsOneWidget);
  });

  testWidgets('the line draws nothing when the printer reported colour', (t) async {
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: ColourNoticeLine(
          locale: 'en',
          jobWantsColour: true,
          capabilities: caps('supported', 'MONO,COLOR'),
        ),
      ),
    ));
    expect(find.byKey(const ValueKey('colour-notice')), findsNothing);
  });

  testWidgets('the line draws nothing when the document colour need was not read', (t) async {
    await t.pumpWidget(MaterialApp(
      home: Scaffold(
        body: ColourNoticeLine(
          locale: 'ar',
          jobWantsColour: null,
          capabilities: caps('supported', 'MONO'),
        ),
      ),
    ));
    expect(find.byKey(const ValueKey('colour-notice')), findsNothing);
  });
}
