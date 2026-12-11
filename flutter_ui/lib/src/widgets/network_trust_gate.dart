import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/network_trust.dart';
import 'bidi_text.dart';

const Map<String, Map<String, String>> _trustStrings = {
  'askTitle': {'ar': 'هل تثق في هذه الشبكة؟', 'en': 'Do you trust this network?'},
  'askBody': {
    'ar': 'لن يبحث التطبيق عن طابعات أو يرسل مستندات عبر هذه الشبكة قبل أن تؤكد أنك تعرفها.',
    'en': 'The app will not look for printers or send documents on this network until you confirm you know it.',
  },
  'confirm': {'ar': 'أثق في هذه الشبكة', 'en': 'I trust this network'},
  'cancel': {'ar': 'ليس الآن', 'en': 'Not now'},
  'blocked': {
    'ar': 'الشبكة الحالية عامة، والبحث عن الطابعات متوقف عليها.',
    'en': 'This looks like a public network, so printer search is off on it.',
  },
  'noticeTitle': {'ar': 'قبل بدء البحث', 'en': 'Before the search starts'},
  'noticeContinue': {'ar': 'فهمت، ابدأ البحث', 'en': 'Understood, start the search'},
  'confirmFailed': {'ar': 'تعذر حفظ تأكيدك. لم يبدأ البحث.', 'en': 'Your confirmation could not be saved. The search did not start.'},
  'noticeMissing': {
    'ar': 'لم يصل تنبيه البحث من محرك الطباعة، لذلك لم يبدأ البحث.',
    'en': 'The scan notice did not arrive from the print engine, so the search did not start.',
  },
  // 51.57: the engine sends a key and this is where it becomes words. The number is a placeholder because the
  // cap belongs to the engine that enforces it: substituting it here is what stops the sentence promising a
  // bound the sweep does not keep.
  'noticeUnknown': {
    'ar': 'لم يصل تنبيه البحث بصيغة يعرفها هذا الإصدار، لذلك لم يبدأ البحث.',
    'en': 'The scan notice arrived in a form this build does not know, so the search did not start.',
  },
  // The key the engine sends is the table's key, verbatim: a rename on either side would silently turn a notice
  // into "this build has no words for it", which blocks a scan for a reason nobody could see.
  'SCAN_NOTICE': {
    'ar': 'سيفحص التطبيق الأجهزة على شبكتك المحلية (حتى {n} عنوانًا) للبحث عن الطابعات. '
        'لا يُرسل أي شيء إلى الإنترنت.',
    'en': 'The app will check the devices on your local network (up to {n} addresses) looking for printers. '
        'Nothing is sent to the internet.',
  },
};

/// 51.57: the notice for [key], in the language on screen, with the engine's own cap in it. Null when this build
/// has no words for the key: the caller blocks the scan rather than showing a key or another language's sentence.
String? trustNoticeText(String lang, String key, int maxHosts) {
  final k = key.trim();
  if (k.isEmpty) return null;
  final row = _trustStrings[k];
  if (row == null) return null;
  final sentence = row[lang == 'en' ? 'en' : 'ar']!;
  // The cap arrives from the host that enforces it. A host that sent no cap leaves the sentence saying what it
  // can honestly say - the count is the only thing substituted, and a missing one is not invented.
  if (!sentence.contains('{n}')) return sentence;
  if (maxHosts <= 0) return null;
  return sentence.replaceAll('{n}', '$maxHosts');
}

String trustText(String lang, String key) => _trustStrings[key]![lang == 'en' ? 'en' : 'ar']!;

/// Asks the host whether the network is trusted before a scan (rows 42.3, 42.4).
///
/// Returns true when the scan may start. A host that does not answer at all (older host) does not
/// block here: the host enforces its own rule and the sweep's refusal comes back to the UI as its
/// own sentence. A host that answers without the notice DOES block - silence is never yes.
///
/// Row 42.4: when the host sends a scan notice, it is on screen before the scan starts and the scan
/// waits for the user's answer.
///
/// Row 51.57: the host sends a KEY and the words are this file's, in the language the screen is speaking. It used
/// to send a finished Arabic sentence that went on screen as-is, so an English screen read Arabic; the sentence
/// and its privacy promise now live in [_trustStrings], in both languages, with the engine's own cap substituted.
Future<bool> ensureNetworkTrusted(BuildContext context, TolbaBridge bridge, String lang) async {
  final trust = await bridge.getNetworkTrust();
  switch (trust.decision) {
    case NetworkTrustDecision.unavailable:
      return true;
    case NetworkTrustDecision.allow:
      // 51.57: the host sends a key and this screen words it. An empty key is the old blank notice - a failure
      // to obtain it, not permission to scan - and a key this build does not know is the same failure, said
      // differently, because "did not arrive" would be false for it.
      final notice = trustNoticeText(lang, trust.scanNoticeKey, trust.scanMaxHosts);
      if (notice == null) {
        if (context.mounted) {
          ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: BidiText(trustText(lang,
                trust.scanNoticeKey.trim().isEmpty ? 'noticeMissing' : 'noticeUnknown')),
          ));
        }
        return false;
      }
      if (!context.mounted) return false;
      final seen = await showDialog<bool>(
        context: context,
        barrierDismissible: false,
        builder: (ctx) => AlertDialog(
          title: Text(trustText(lang, 'noticeTitle')),
          content: SingleChildScrollView(child: BidiText(notice, key: const ValueKey('scan-notice-text'))),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(trustText(lang, 'cancel'))),
            FilledButton(
              key: const ValueKey('scan-notice-continue'),
              onPressed: () => Navigator.pop(ctx, true),
              child: Text(trustText(lang, 'noticeContinue')),
            ),
          ],
        ),
      );
      if (seen != true) return false;
      // 42.4: the notice was on screen and the user continued. The host refuses a sweep until this lands.
      await bridge.acknowledgeScanNotice();
      return true;
    case NetworkTrustDecision.blockPublic:
      if (context.mounted) {
        // 51.57: this screen's own words. A host sentence shown here is how one language ends up inside a
        // screen showing the other, which is the defect this row was written for.
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: BidiText(trustText(lang, 'blocked')),
        ));
      }
      return false;
    case NetworkTrustDecision.askUser:
      if (!context.mounted) return false;
      final yes = await showDialog<bool>(
        context: context,
        builder: (ctx) => AlertDialog(
          title: Text(trustText(lang, 'askTitle')),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(trustText(lang, 'askBody')),
              if (trustNoticeText(lang, trust.scanNoticeKey, trust.scanMaxHosts) != null) ...[
                const SizedBox(height: 12),
                BidiText(trustNoticeText(lang, trust.scanNoticeKey, trust.scanMaxHosts)!),
              ],
            ],
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(trustText(lang, 'cancel'))),
            FilledButton(onPressed: () => Navigator.pop(ctx, true), child: Text(trustText(lang, 'confirm'))),
          ],
        ),
      );
      if (yes != true) return false;
      final saved = await bridge.confirmTrustedNetwork(trust.networkId);
      if (!saved && context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(trustText(lang, 'confirmFailed'))));
      }
      // The trust dialog carried the notice text, so a saved confirmation means the notice was seen.
      if (saved) await bridge.acknowledgeScanNotice();
      return saved;
  }
}
