import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/engine_flags.dart';
import 'secure_print_strings.dart';
import 'field_label.dart';

/// Secure-print PIN gate: the field is offered only when the engine says it is
/// supported AND the chosen protocol is IPP.
bool securePrintFieldAvailable({required EngineFlags flags, required String protocol}) =>
    flags.securePrintPin && protocol.trim().toUpperCase() == 'IPP';

/// Obscured PIN field. The PIN lives only in [controller]; the caller clears
/// it after submit. Nothing here stores or logs it.
class SecurePrintCard extends StatefulWidget {
  const SecurePrintCard({super.key, required this.controller, this.enabled = true});

  final TextEditingController controller;
  final bool enabled;

  @override
  State<SecurePrintCard> createState() => _SecurePrintCardState();
}

class _SecurePrintCardState extends State<SecurePrintCard> {
  bool _shown = false;

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    final cs = Theme.of(context).colorScheme;
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              const Icon(Icons.lock_outline_rounded, size: 20),
              const SizedBox(width: 8),
              Expanded(
                child: Semantics(
                  header: true,
                  child: Text(securePrintText(lang, 'title'),
                      style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14)),
                ),
              ),
            ]),
            const SizedBox(height: 6),
            Text(securePrintText(lang, 'sub'), style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 12),
            TextField(
              key: const ValueKey('secure-print-pin'),
              controller: widget.controller,
              enabled: widget.enabled,
              obscureText: !_shown,
              keyboardType: TextInputType.number,
              inputFormatters: [
                const _FoldDigitsFormatter(),
                FilteringTextInputFormatter.digitsOnly,
                LengthLimitingTextInputFormatter(12),
              ],
              enableSuggestions: false,
              autocorrect: false,
              enableIMEPersonalizedLearning: false,
              autofillHints: const <String>[],
              textInputAction: TextInputAction.done,
              decoration: InputDecoration(
                label: fieldLabel(securePrintText(lang, 'label')),
                border: const OutlineInputBorder(),
                suffixIcon: IconButton(
                  key: const ValueKey('secure-print-toggle'),
                  tooltip: securePrintText(lang, _shown ? 'hide' : 'show'),
                  icon: Icon(_shown ? Icons.visibility_off_outlined : Icons.visibility_outlined),
                  onPressed: () => setState(() => _shown = !_shown),
                ),
              ),
            ),
            const SizedBox(height: 8),
            Text(securePrintText(lang, 'caveat'), style: TextStyle(fontSize: 11, color: cs.outline)),
          ],
        ),
      ),
    );
  }
}

/// Shown instead of the field when the engine supports secure print but the
/// chosen protocol is not IPP. Never silently drops a PIN.
class SecurePrintNeedsIppNote extends StatelessWidget {
  const SecurePrintNeedsIppNote({super.key});

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    return Text(
      securePrintText(lang, 'needsIpp'),
      key: const ValueKey('secure-print-needs-ipp'),
      style: TextStyle(fontSize: 12, color: Theme.of(context).colorScheme.outline),
    );
  }
}

/// Arabic keyboards may type Arabic-Indic (٠-٩) or Persian (۰-۹) digits. Fold
/// them to ASCII as they are typed so they are not silently dropped and the
/// printer receives the PIN it expects.
class _FoldDigitsFormatter extends TextInputFormatter {
  const _FoldDigitsFormatter();

  @override
  TextEditingValue formatEditUpdate(TextEditingValue oldValue, TextEditingValue newValue) {
    final out = StringBuffer();
    for (final r in newValue.text.runes) {
      if (r >= 0x0660 && r <= 0x0669) {
        out.writeCharCode(0x30 + (r - 0x0660));
      } else if (r >= 0x06F0 && r <= 0x06F9) {
        out.writeCharCode(0x30 + (r - 0x06F0));
      } else {
        out.writeCharCode(r);
      }
    }
    return newValue.copyWith(text: out.toString());
  }
}
