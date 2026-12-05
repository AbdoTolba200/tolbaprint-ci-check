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
};

String trustText(String lang, String key) => _trustStrings[key]![lang == 'en' ? 'en' : 'ar']!;

/// Asks the host whether the network is trusted before a scan (rows 42.3, 42.4).
///
/// Returns true when the scan may start. A host that does not answer at all (older host) does not
/// block here: the host enforces its own rule and the sweep's refusal comes back to the UI as its
/// own sentence. A host that answers without the notice DOES block - silence is never yes.
///
/// Row 42.4: when the host sends a scan notice, it is on screen before the scan starts and the scan
/// waits for the user's answer. The text is the host's own, never one written here.
Future<bool> ensureNetworkTrusted(BuildContext context, TolbaBridge bridge, String lang) async {
  final trust = await bridge.getNetworkTrust();
  switch (trust.decision) {
    case NetworkTrustDecision.unavailable:
      return true;
    case NetworkTrustDecision.allow:
      if (trust.scanNotice.isEmpty) {
        // 42.4: a blank notice is a failure to obtain it, not permission to scan. The host refuses a
        // sweep without the acknowledgement, so scanning here would reach the user as "no printers found".
        if (context.mounted) {
          ScaffoldMessenger.of(context).showSnackBar(SnackBar(
            content: BidiText(trust.reason.isNotEmpty ? trust.reason : trustText(lang, 'noticeMissing')),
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
          content: SingleChildScrollView(child: BidiText(trust.scanNotice, key: const ValueKey('scan-notice-text'))),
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
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: BidiText(trust.reason.isNotEmpty ? trust.reason : trustText(lang, 'blocked')),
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
              if (trust.scanNotice.isNotEmpty) ...[
                const SizedBox(height: 12),
                BidiText(trust.scanNotice),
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
