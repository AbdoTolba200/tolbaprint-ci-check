import 'package:flutter/material.dart';

import '../models/tls_pin_status.dart';
import 'banner.dart';
import 'tls_pin_strings.dart';

typedef TlsPinCall = Future<Map<String, dynamic>?> Function();

/// Trusts the certificate the printer presents now. The argument is the
/// fingerprint the user compared on screen, and it travels with the call: the
/// host refuses a blank one, pins only what the printer presents at that moment,
/// and answers CERT_CHANGED_SINCE_SHOWN when it moved on after the dialog.
typedef TlsTrustCall = Future<Map<String, dynamic>?> Function(String fingerprint);

/// TLS certificate status and explicit-trust controls for a printer.
/// Never trusts automatically: the only path to pinning is the dialog's
/// "Trust this certificate" button, which shows the fingerprint first.
/// Hidden when the host cannot report a pin state (older host, no IPP endpoint).
class TlsPinCard extends StatefulWidget {
  const TlsPinCard({
    super.key,
    required this.load,
    required this.trust,
    required this.clear,
    this.initialStatus,
  });

  final TlsPinCall load;
  final TlsTrustCall trust;
  final TlsPinCall clear;

  /// A status the caller already read. Seeded, the card renders that
  /// certificate immediately instead of hiding until its own load returns,
  /// which is what a caller that shows the card under a refusal needs.
  final TlsPinStatusVm? initialStatus;

  @override
  State<TlsPinCard> createState() => _TlsPinCardState();
}

class _TlsPinCardState extends State<TlsPinCard> {
  TlsPinStatusVm? _status;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    final seed = widget.initialStatus;
    if (seed != null) {
      // Already read by the caller: show it now. The refresh button and the
      // post-trust refresh still read the host.
      _status = seed;
    } else {
      _refresh();
    }
  }

  Future<void> _refresh() async {
    final s = TlsPinStatusVm.fromMap(await widget.load());
    if (mounted) setState(() => _status = s);
  }

  void _snack(String text) {
    ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));
  }

  /// Shows the certificate, then trusts exactly the fingerprint it showed. When
  /// the printer has moved on to a different certificate in the meantime, the new
  /// one is fetched and shown in the dialog again instead of pinning anything.
  Future<void> _review(TlsPinStatusVm s) async {
    var current = s;
    var certChanged = false;
    while (mounted) {
      final lang = Localizations.localeOf(context).languageCode;
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (_) => _TrustDialog(status: current, certChanged: certChanged),
      );
      if (confirmed != true || !mounted) return;
      setState(() => _busy = true);
      final res = await widget.trust(current.presentedFingerprint);
      if (!mounted) return;
      setState(() => _busy = false);
      final code = '${res?['error'] ?? ''}';
      if (res != null && res['ok'] != false) {
        _snack(tlsPinText(lang, 'trusted'));
        await _refresh();
        return;
      }
      if (code == 'CERT_CHANGED_SINCE_SHOWN') {
        // Refresh before saying anything: if the printer now matches the stored
        // pin, a "the certificate changed" message would contradict the card, so
        // in that case nothing is shown and the dialog is not reopened.
        await _refresh();
        if (!mounted) return;
        final fresh = _status;
        if (fresh == null || !fresh.hasPresented) {
          // The refresh failed or the printer presents nothing now. That is not
          // evidence the certificate changed, so it does not say it did.
          _snack(tlsPinText(lang, 'errCouldNotCheck'));
          return;
        }
        if (fresh.state == TlsPinState.pinnedMatch) return;
        _snack(tlsPinErrorText(lang, code));
        current = fresh;
        certChanged = true;
        continue;
      }
      _snack(tlsPinErrorText(lang, code));
      await _refresh();
      return;
    }
  }

  Future<void> _remove() async {
    final lang = Localizations.localeOf(context).languageCode;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        key: const ValueKey('tls-remove-dialog'),
        title: Text(tlsPinText(lang, 'rmTitle')),
        content: Text(tlsPinText(lang, 'rmBody')),
        actions: [
          TextButton(onPressed: () => Navigator.of(ctx).pop(false), child: Text(tlsPinText(lang, 'dlgCancel'))),
          FilledButton(
            key: const ValueKey('tls-remove-confirm'),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(tlsPinText(lang, 'remove')),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _busy = true);
    final res = await widget.clear();
    if (!mounted) return;
    setState(() => _busy = false);
    _snack(res == null || res['ok'] == false ? tlsPinErrorText(lang, '${res?['error'] ?? ''}') : tlsPinText(lang, 'removed'));
    await _refresh();
  }

  @override
  Widget build(BuildContext context) {
    final s = _status;
    if (s == null) return const SizedBox.shrink();
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => tlsPinText(lang, k);
    final cs = Theme.of(context).colorScheme;
    final changed = s.state == TlsPinState.pinnedChanged;
    return Card(
      key: const ValueKey('tls-pin-card'),
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              // The verified shield is for a real match only. A stored pin with no
              // handshake since, or no pin at all, must not look verified.
              Icon(
                switch (s.state) {
                  TlsPinState.pinnedMatch => Icons.verified_user_outlined,
                  TlsPinState.pinnedChanged => Icons.gpp_maybe_outlined,
                  TlsPinState.pinnedNotSeen => Icons.help_outline,
                  TlsPinState.notPinned => Icons.shield_outlined,
                  TlsPinState.noCertSeen => Icons.shield_outlined,
                  TlsPinState.noEndpoint => Icons.shield_outlined,
                },
                size: 20,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(t('title'), style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14)),
                ),
              ),
              IconButton(
                key: const ValueKey('tls-refresh'),
                tooltip: t('refresh'),
                onPressed: _busy ? null : _refresh,
                icon: const Icon(Icons.refresh_rounded),
              ),
            ]),
            if (s.host.isNotEmpty)
              Text('${t('endpoint')}: ${s.host}${s.port > 0 ? ':${s.port}' : ''}',
                  style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 10),
            if (changed) ...[
              InlineBanner(
                key: const ValueKey('tls-changed-banner'),
                variant: InlineBannerVariant.critical,
                message: '${t('changedTitle')} ${t('changedBody')}',
              ),
              const SizedBox(height: 10),
            ] else
              Text(
                // Every state is listed. No default arm: a new state must fail to
                // compile here rather than fall through to "Trusted".
                switch (s.state) {
                  TlsPinState.noCertSeen => t('noCert'),
                  TlsPinState.notPinned => t('notPinned'),
                  // A stored pin with no handshake since is not a match.
                  TlsPinState.pinnedNotSeen => t('pinnedNotSeen'),
                  TlsPinState.pinnedMatch => t('match'),
                  TlsPinState.pinnedChanged => t('changedBody'),
                  TlsPinState.noEndpoint => t('noCert'),
                },
                style: const TextStyle(fontSize: 13),
              ),
            if (s.hasPinned) ...[
              const SizedBox(height: 8),
              _FingerprintRow(label: t('savedFp'), value: s.pinnedFingerprint),
            ],
            if (s.hasPresented && s.state != TlsPinState.pinnedMatch) ...[
              const SizedBox(height: 8),
              _FingerprintRow(label: t('presentedFp'), value: s.presentedFingerprint),
            ],
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                // Trust is offered only when a certificate has actually been seen.
                if (s.hasPresented &&
                    (s.state == TlsPinState.notPinned || s.state == TlsPinState.pinnedChanged))
                  FilledButton(
                    key: const ValueKey('tls-review'),
                    onPressed: _busy ? null : () => _review(s),
                    child: Text(changed ? t('reviewNew') : t('review')),
                  ),
                if (s.hasPinned)
                  OutlinedButton(
                    key: const ValueKey('tls-remove'),
                    onPressed: _busy ? null : _remove,
                    child: Text(t('remove')),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _FingerprintRow extends StatelessWidget {
  const _FingerprintRow({required this.label, required this.value});
  final String label;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(label, style: TextStyle(fontSize: 11, color: Theme.of(context).colorScheme.outline)),
        // Fingerprints are always left-to-right hex, even in Arabic.
        Directionality(
          textDirection: TextDirection.ltr,
          child: SelectableText(value, style: const TextStyle(fontFamily: 'monospace', fontSize: 12)),
        ),
      ],
    );
  }
}

class _TrustDialog extends StatelessWidget {
  const _TrustDialog({required this.status, this.certChanged = false});
  final TlsPinStatusVm status;

  /// True when the printer presented a different certificate between the first
  /// look and the confirmation, so this dialog is showing a freshly fetched one.
  final bool certChanged;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => tlsPinText(lang, k);
    return AlertDialog(
      key: const ValueKey('tls-trust-dialog'),
      title: Text(t('dlgTitle')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            if (status.state == TlsPinState.pinnedChanged) ...[
              Text(t('dlgChangedExtra'),
                  style: TextStyle(fontWeight: FontWeight.w800, color: Theme.of(context).colorScheme.error)),
              const SizedBox(height: 10),
            ],
            if (certChanged) ...[
              Text(t('dlgCertChangedNow'),
                  style: TextStyle(fontWeight: FontWeight.w800, color: Theme.of(context).colorScheme.error)),
              const SizedBox(height: 10),
            ],
            Text(t('dlgBody')),
            const SizedBox(height: 12),
            _FingerprintRow(label: t('presentedFp'), value: status.presentedFingerprint),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('tls-cancel'),
          onPressed: () => Navigator.of(context).pop(false),
          child: Text(t('dlgCancel')),
        ),
        FilledButton(
          key: const ValueKey('tls-trust-confirm'),
          onPressed: () => Navigator.of(context).pop(true),
          child: Text(t('dlgTrust')),
        ),
      ],
    );
  }
}
