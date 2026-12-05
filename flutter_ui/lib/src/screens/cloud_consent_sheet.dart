import 'package:flutter/material.dart';

import 'brain_strings.dart';

/// Consent screen shown when the user adds a cloud key. Returns true only on
/// an explicit Accept. Decline, swipe-down and back all return false, so the
/// key is never saved by accident.
Future<bool> showCloudConsent(
  BuildContext context, {
  required String languageCode,
  required String providerName,
}) async {
  final accepted = await showModalBottomSheet<bool>(
    context: context,
    isScrollControlled: true,
    isDismissible: true,
    useSafeArea: true,
    builder: (ctx) => _ConsentBody(languageCode: languageCode, providerName: providerName),
  );
  return accepted == true;
}

class _ConsentBody extends StatelessWidget {
  const _ConsentBody({required this.languageCode, required this.providerName});

  final String languageCode;
  final String providerName;

  Widget _point(IconData icon, String text) => Padding(
        padding: const EdgeInsets.only(bottom: 12),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Icon(icon, size: 20),
            const SizedBox(width: 12),
            Expanded(child: Text(text)),
          ],
        ),
      );

  @override
  Widget build(BuildContext context) {
    final l = languageCode;
    return SingleChildScrollView(
      padding: const EdgeInsets.fromLTRB(24, 24, 24, 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(bs(l, 'consent.title'),
              style: const TextStyle(fontSize: 20, fontWeight: FontWeight.w900)),
          const SizedBox(height: 16),
          _point(Icons.upload_rounded, bs(l, 'consent.sent')),
          _point(Icons.chat_bubble_outline_rounded, bs(l, 'consent.assistant')),
          _point(Icons.cloud_outlined, '${bs(l, 'consent.to')}: $providerName'),
          _point(Icons.toggle_on_outlined, bs(l, 'consent.optional')),
          _point(Icons.save_outlined, bs(l, 'consent.learn')),
          _point(Icons.undo_rounded, bs(l, 'consent.revoke')),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: OutlinedButton(
                  key: const Key('consent-decline'),
                  onPressed: () => Navigator.of(context).pop(false),
                  child: Text(bs(l, 'consent.decline')),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: FilledButton(
                  key: const Key('consent-accept'),
                  onPressed: () => Navigator.of(context).pop(true),
                  child: Text(bs(l, 'consent.accept')),
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
