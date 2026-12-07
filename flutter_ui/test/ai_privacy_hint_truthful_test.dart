import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';

/// What the app says leaves the device has to match what leaves it.
///
/// The payload carries the printer's model, its reported state and diagnostics, the last few print
/// attempts and the earlier messages in the chat, with network addresses removed before sending
/// (AiPromptRedaction on the host side, asserted in AiPayloadPrivacyTest). The old hint said "only
/// the printer state and recent jobs are shared", which was false by omission, and the old FAQ line
/// said "real diagnostic data only", which reads as "only diagnostics". These tests fail if either
/// narrow sentence comes back.
void main() {
  test('the AI hint names what the payload carries and claims no "only"', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));

    expect(en.aiChatEmpty, contains('model'));
    expect(en.aiChatEmpty, contains('state and diagnostics'));
    expect(en.aiChatEmpty, contains('print attempts'));
    expect(en.aiChatEmpty, contains('earlier messages'));
    expect(en.aiChatEmpty, contains('Network addresses are removed'));
    expect(en.aiChatEmpty, isNot(contains('Only the printer state')));

    expect(ar.aiChatEmpty, contains('طراز'));
    expect(ar.aiChatEmpty, contains('تشخيص'));
    expect(ar.aiChatEmpty, contains('محاولات الطباعة'));
    expect(ar.aiChatEmpty, contains('الرسائل السابقة'));
    expect(ar.aiChatEmpty, contains('تُزال عناوين الشبكة'));
    expect(ar.aiChatEmpty, isNot(contains('فقط')));
  });

  test('the FAQ line no longer reads as "only diagnostics"', () async {
    final en = await AppLocalizations.delegate.load(const Locale('en'));
    final ar = await AppLocalizations.delegate.load(const Locale('ar'));

    expect(en.helpFaqAiA, isNot(contains('real diagnostic data only')));
    expect(en.helpFaqAiA, contains('earlier messages'));
    expect(en.helpFaqAiA, contains('network addresses removed'));
    expect(ar.helpFaqAiA, isNot(contains('الحقيقية فقط')));
    expect(ar.helpFaqAiA, contains('الرسائل السابقة'));
  });

  test('the consent line does not promise the name the user typed is sent', () {
    // The name is the user's own label for their printer and is no longer in the payload, so the
    // consent sentence must not list it. It must list the chat history, which does leave.
    expect(bs('en', 'consent.assistant'), isNot(contains('name and model')));
    expect(bs('en', 'consent.assistant'), contains('the earlier messages in this chat'));
    expect(bs('ar', 'consent.assistant'), isNot(contains('اسم الطابعة')));
    expect(bs('ar', 'consent.assistant'), contains('الرسائل السابقة'));
  });
}
