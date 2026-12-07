import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';

/// The AI subtitle says where the answers come from, not what leaves the device.
///
/// "Based on real diagnostic data only" can be read as a list of what is sent, which is the same
/// ambiguity the chat hint and the FAQ line were fixed for. This sentence now states the grounding
/// and makes no claim about the payload, so a reader cannot take it for a privacy promise.
void main() {
  test('the AI subtitle claims grounding, not a payload list', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));

    expect(en.aiSubtitle, contains('what the printer actually reported'));
    expect(en.aiSubtitle, isNot(contains('only')));
    expect(ar.aiSubtitle, contains('ما أبلغت به الطابعة'));
    expect(ar.aiSubtitle, isNot(contains('فقط')));
  });
}
