import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../models/interrupted_send.dart';
import 'bidi_text.dart';
import 'interrupted_send_strings.dart';
import 'field_label.dart';

/// What the user picked. [page] is set only for [InterruptedChoiceKind.continueFromPage];
/// [pages] (the raw typed selection, e.g. "3-7, 9") only for
/// [InterruptedChoiceKind.pageSelection].
enum InterruptedChoiceKind { resendAll, continueFromPage, pageSelection }

class InterruptedChoice {
  const InterruptedChoice(this.kind, {this.page, this.pages});
  final InterruptedChoiceKind kind;
  final int? page;
  final String? pages;
}

/// Parses the typed first-unprinted page. Null when not a whole number in
/// 1..[totalPages] (any positive number when the total is unknown).
int? parseResumePage(String text, {int? totalPages}) {
  // Arabic keyboards type Arabic-Indic (٠-٩) or Persian (۰-۹) digits.
  final n = int.tryParse(normalizePageDigits(text).trim());
  if (n == null || n < 1) return null;
  if (totalPages != null && totalPages > 0 && n > totalPages) return null;
  return n;
}

/// Arabic-Indic (٠-٩) and Persian (۰-۹) digits and the Arabic comma (،) folded
/// to ASCII, so the selection reaches the engine in the shape it parses.
String normalizePageDigits(String text) {
  final out = StringBuffer();
  for (final rune in text.runes) {
    if (rune >= 0x0660 && rune <= 0x0669) {
      out.writeCharCode(0x30 + (rune - 0x0660));
    } else if (rune >= 0x06F0 && rune <= 0x06F9) {
      out.writeCharCode(0x30 + (rune - 0x06F0));
    } else if (rune == 0x060C || rune == 0x061B) {
      // Arabic comma and Arabic semicolon: the engine parses only ','.
      out.write(',');
    } else if (rune == 0x2010 || rune == 0x2011 || rune == 0x2012 ||
        rune == 0x2013 || rune == 0x2014 || rune == 0x2015 || rune == 0x2212) {
      // hyphen, non-breaking hyphen, figure dash, en dash, em dash, horizontal
      // bar and minus sign: the engine parses only '-'.
      out.write('-');
    } else if (rune == 0x00A0 || rune == 0x2007 || rune == 0x202F) {
      // non-breaking spaces: the engine's tokenizer expects a normal space.
      out.write(' ');
    } else {
      out.writeCharCode(rune);
    }
  }
  return out.toString();
}

/// Permissive local shape check for a typed page selection: digits, commas,
/// spaces and dashes only. It only decides whether the send button can be
/// pressed. `planResume` is what accepts or refuses the selection, and its
/// reason is what the user is shown.
bool looksLikePageSelection(String text) {
  final s = normalizePageDigits(text).trim();
  if (s.isEmpty) return false;
  if (!RegExp(r'[0-9]').hasMatch(s)) return false;
  return RegExp(r'^[0-9,\s\-\u2013\u2014]+$').hasMatch(s);
}

/// Digits as typed, Arabic-Indic and Persian included: the field takes them and
/// [normalizePageDigits] folds them before anything is sent.
final TextInputFormatter _digitsFormatter =
    FilteringTextInputFormatter.allow(RegExp(r'[0-9\u0660-\u0669\u06F0-\u06F9]'));

/// A page selection: digits in any script, the ASCII and Arabic comma, dashes
/// and spaces, so a range like `٣-٧، ٩` stays typable.
final TextInputFormatter _selectionFormatter = FilteringTextInputFormatter.allow(
  RegExp(r'[0-9\u0660-\u0669\u06F0-\u06F9,\u060C\u061B\-\u2010\u2011\u2012\u2013\u2014\u2015\u2212\s]'),
);

/// Asks what to do after an uncertain send. Null = user chose to do nothing.
/// [canContinue] must be true only when the engine says continuing is possible (PDF).
///
/// [send] is what the record said about this send, when it said anything. It only
/// changes the wording: with unit counts the dialog says what the record counts, without
/// them it says it cannot tell. It never decides anything and never enables a choice the
/// engine refused.
Future<InterruptedChoice?> showInterruptedSendDialog(
  BuildContext context, {
  required bool canContinue,
  int? totalPages,
  InterruptedSendVm? send,
  String printerName = '',
}) {
  return showDialog<InterruptedChoice>(
    context: context,
    barrierDismissible: false,
    builder: (_) => _InterruptedSendDialog(
      canContinue: canContinue,
      totalPages: totalPages,
      send: send,
      printerName: printerName,
    ),
  );
}

/// Shown when the typed selection includes pages the first attempt never asked
/// for. True only when the user explicitly chooses to send anyway.
Future<bool?> showOutsideOriginalSelectionDialog(
  BuildContext context, {
  required List<int> pages,
}) {
  final lang = Localizations.localeOf(context).languageCode;
  String t(String k) => interruptedText(lang, k);
  return showDialog<bool>(
    context: context,
    builder: (ctx) => AlertDialog(
      key: const ValueKey('interrupted-outside-dialog'),
      title: Text(t('pagesOutsideTitle')),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(t('pagesOutsideBody')),
            const SizedBox(height: 8),
            Text(
              pages.join(', '),
              style: const TextStyle(fontWeight: FontWeight.w800),
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('interrupted-outside-back'),
          onPressed: () => Navigator.of(ctx).pop(false),
          child: Text(t('pagesOutsideBack')),
        ),
        FilledButton(
          key: const ValueKey('interrupted-outside-send'),
          onPressed: () => Navigator.of(ctx).pop(true),
          child: Text(t('pagesOutsideSend')),
        ),
      ],
    ),
  );
}

enum _PageMode { continueFrom, selectPages }

class _InterruptedSendDialog extends StatefulWidget {
  const _InterruptedSendDialog({required this.canContinue, this.totalPages, this.send, this.printerName = ''});
  final String printerName;
  final bool canContinue;
  final int? totalPages;
  final InterruptedSendVm? send;

  @override
  State<_InterruptedSendDialog> createState() => _InterruptedSendDialogState();
}

class _InterruptedSendDialogState extends State<_InterruptedSendDialog> {
  final _page = TextEditingController();
  final _pages = TextEditingController();
  _PageMode _mode = _PageMode.continueFrom;

  @override
  void dispose() {
    _page.dispose();
    _pages.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => interruptedText(lang, k);
    final cs = Theme.of(context).colorScheme;
    final page = parseResumePage(_page.text, totalPages: widget.totalPages);
    final typed = _page.text.trim().isNotEmpty;
    final pagesTyped = _pages.text.trim();
    final pagesOk = looksLikePageSelection(pagesTyped);
    final knownTotal = widget.totalPages != null && widget.totalPages! > 0;
    // With units the record has already said how much it counts, so the old line about
    // the app not knowing how much printed would be false here.
    final cannotKnow = widget.send?.hasUnits == true
        ? t('pagesCannotKnowWithUnits')
        : t('pagesCannotKnow');
    return AlertDialog(
      key: const ValueKey('interrupted-send-dialog'),
      // What the record can say, not a constant: with units the dialog names the counts,
      // without them it says it cannot tell. Both titles and bodies are whole sentences
      // chosen in interrupted_send_strings.dart; nothing is assembled here.
      title: Text(widget.send == null
          ? t('title')
          : interruptedTitle(widget.send!, lang)),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(widget.send == null
                ? t('body')
                : interruptedBody(widget.send!, lang)),
            // 36.4: which printer this part of the job went to. Shown only when the
            // printer is known by name; no name is made up.
            if (widget.printerName.trim().isNotEmpty) ...[
              const SizedBox(height: 8),
              Text(
                // A printer name is often Arabic with a Latin model after it, and the label before it is
                // Arabic: without an isolate the Latin run reorders against the label. isolateValue, at
                // composition, as bidi_text.dart says: the value is a placeholder in this sentence, so it is
                // wrapped where it is passed in, not at paint time.
                '${lang == 'ar' ? 'الطابعة' : 'Printer'}: ${isolateValue(widget.printerName.trim())}',
                key: const ValueKey('interrupted-printer-name'),
                style: const TextStyle(fontWeight: FontWeight.w700),
              ),
            ],
            // The record is evidence, not proof: the choice stays the user's, and the
            // line only appears when there is something to be evidence about.
            if (widget.send?.hasUnits == true) ...[
              const SizedBox(height: 8),
              Text(
                interruptedEvidenceHint(lang),
                style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
              ),
            ],
            const SizedBox(height: 16),
            if (widget.canContinue) ...[
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  ChoiceChip(
                    key: const ValueKey('interrupted-mode-continue'),
                    label: Text(t('continue')),
                    selected: _mode == _PageMode.continueFrom,
                    onSelected: (_) => setState(() => _mode = _PageMode.continueFrom),
                  ),
                  ChoiceChip(
                    key: const ValueKey('interrupted-mode-pages'),
                    label: Text(t('choosePages')),
                    selected: _mode == _PageMode.selectPages,
                    onSelected: (_) => setState(() => _mode = _PageMode.selectPages),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              if (_mode == _PageMode.continueFrom)
                TextField(
                  key: const ValueKey('interrupted-page'),
                  controller: _page,
                  keyboardType: TextInputType.number,
                  inputFormatters: [_digitsFormatter],
                  onChanged: (_) => setState(() {}),
                  decoration: InputDecoration(
                    label: fieldLabel(t('pageLabel')),
                    helperText: t('pageHint'),
                    helperMaxLines: 3,
                    errorText: typed && page == null ? t('invalidPage') : null,
                    border: const OutlineInputBorder(),
                  ),
                )
              else ...[
                TextField(
                  key: const ValueKey('interrupted-pages'),
                  controller: _pages,
                  keyboardType: TextInputType.text,
                  inputFormatters: [_selectionFormatter],
                  onChanged: (_) => setState(() {}),
                  decoration: InputDecoration(
                    label: fieldLabel(t('pagesLabel')),
                    helperText: knownTotal ? '${t('pagesHint')}\n${t('pagesTotal')}${widget.totalPages}' : t('pagesHint'),
                    helperMaxLines: 4,
                    errorText: pagesTyped.isNotEmpty && !pagesOk ? t('pagesInvalid') : null,
                    border: const OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 8),
                Text(
                  knownTotal ? cannotKnow : '$cannotKnow ${t('pagesUnknownTotal')}',
                  style: TextStyle(fontSize: 12, color: cs.outline),
                ),
              ],
            ] else
              Text(t('pdfOnly'), style: TextStyle(fontSize: 12, color: cs.outline)),
            const SizedBox(height: 12),
            Text(t('resendAllHint'), style: TextStyle(fontSize: 12, color: cs.outline)),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const ValueKey('interrupted-cancel'),
          onPressed: () => Navigator.of(context).pop(),
          child: Text(t('cancel')),
        ),
        OutlinedButton(
          key: const ValueKey('interrupted-resend'),
          onPressed: () => Navigator.of(context).pop(const InterruptedChoice(InterruptedChoiceKind.resendAll)),
          child: Text(t('resendAll')),
        ),
        if (widget.canContinue && _mode == _PageMode.continueFrom)
          FilledButton(
            key: const ValueKey('interrupted-continue'),
            onPressed: page == null
                ? null
                : () => Navigator.of(context)
                    .pop(InterruptedChoice(InterruptedChoiceKind.continueFromPage, page: page)),
            child: Text(page == null ? t('continue') : '${t('continue')} $page'),
          ),
        if (widget.canContinue && _mode == _PageMode.selectPages)
          FilledButton(
            key: const ValueKey('interrupted-pages-send'),
            onPressed: pagesOk
                ? () => Navigator.of(context).pop(InterruptedChoice(
                      InterruptedChoiceKind.pageSelection,
                      pages: normalizePageDigits(pagesTyped).trim(),
                    ))
                : null,
            child: Text(t('pagesSend')),
          ),
      ],
    );
  }
}
