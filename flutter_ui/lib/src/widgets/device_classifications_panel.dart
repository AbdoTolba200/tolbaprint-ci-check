import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/device_classification.dart';
import '../models/correction_contribution.dart';
import 'correction_contribution_sheet.dart';
import 'bidi_text.dart';

const Map<String, Map<String, String>> _dc = {
  'title': {'ar': 'أجهزة على الشبكة', 'en': 'Devices on the network'},
  'candidates': {'ar': 'أجهزة قد تكون طابعات', 'en': 'Devices that may be printers'},
  'unknown': {'ar': 'أجهزة غير معروفة', 'en': 'Unknown devices'},
  'none': {'ar': 'لا توجد أجهزة مصنّفة.', 'en': 'No classified devices.'},
  'notClassified': {'ar': 'لم يُصنَّف بعد', 'en': 'Not classified yet'},
  'verify': {'ar': 'تحقّق', 'en': 'Verify'},
  'ignore': {'ar': 'تجاهل', 'en': 'Ignore'},
  'unignore': {'ar': 'إلغاء التجاهل', 'en': 'Stop ignoring'},
  'print': {'ar': 'طباعة', 'en': 'Print'},
  'why': {'ar': 'لماذا يظهر هكذا؟', 'en': 'Why is it shown like this?'},
  'correct': {'ar': 'تصحيح التصنيف', 'en': 'Correct the classification'},
  'corrected': {'ar': 'صحّحته أنت', 'en': 'Corrected by you'},
  'verifyUnavailable': {'ar': 'التحقق غير متاح الآن.', 'en': 'Verification is not available right now.'},
  'verifyFailed': {'ar': 'لم يتأكد أنه طابعة.', 'en': 'It was not confirmed as a printer.'},
  'verifyOk': {'ar': 'تم التحقق.', 'en': 'Verified.'},
  'saveFailed': {'ar': 'تعذر حفظ التغيير.', 'en': 'The change could not be saved.'},
  'noExplanation': {'ar': 'لا توجد أدلة محفوظة لهذا الجهاز.', 'en': 'No stored evidence for this device.'},
  'evidence': {'ar': 'الأدلة', 'en': 'Evidence'},
  'against': {'ar': 'ما يعارض', 'en': 'Against'},
  'confidence': {'ar': 'الثقة', 'en': 'Confidence'},
  'close': {'ar': 'إغلاق', 'en': 'Close'},
  'notPrinters': {'ar': 'أجهزة حددتَ أنها ليست طابعات', 'en': 'Devices you marked as not printers'},
  'enterModel': {'ar': 'إدخال الموديل يدويًا', 'en': 'Enter the model by hand'},
  'modelHint': {'ar': 'موديل الجهاز', 'en': 'Device model'},
  'save': {'ar': 'حفظ', 'en': 'Save'},
  'cancel': {'ar': 'إلغاء', 'en': 'Cancel'},
  'savedLocally': {'ar': 'تم الحفظ على هذا الجهاز فقط.', 'en': 'Saved on this device only.'},
};

String dcText(String lang, String key) => _dc[key]![lang == 'en' ? 'en' : 'ar']!;

/// The four classifications the user may pick, as KEYS (51.24/51.63). The host validates them; a key it does not
/// know is refused, and it accepts the key beside the Arabic label it stores.
///
/// These were Arabic words, which is why an English screen showed a picker in Arabic. The screen words the keys
/// now; the host still stores the label it always stored, so nothing already saved changes.
const List<String> correctionKeyChoices = [
  'CONFIRMED_PRINTER',
  'PRINTER_CANDIDATE',
  'UNKNOWN_DEVICE',
  'NOT_A_PRINTER',
];

/// The keys the correction picker offers: exactly the host's list when it sent one, the built-in list when it did
/// not. Never a merge - a merge would keep offering a key the host has stopped accepting.
List<String> correctionChoicesFor(List<String> hostKeys) =>
    hostKeys.isEmpty ? correctionKeyChoices : hostKeys;

/// Marks a device as not a printer (network camera, file server). The host keeps it out of the printer list.
const String notAPrinterKey = 'NOT_A_PRINTER';

/// The word for a band key in the screen's language, or null when this build does not know the key. A null answer
/// is the caller's cue to fall back to the host's own label rather than inventing a word.
///
/// [bandWord] is the same lookup from a [BuildContext], and it answers null when the app's localizations are not
/// above the panel at all, so a panel mounted without them still shows the host's label instead of throwing.
String? bandWord(BuildContext context, String? band) {
  final l10n = Localizations.of<AppLocalizations>(context, AppLocalizations);
  return l10n == null ? null : bandKeyWord(l10n, band);
}

String? bandKeyWord(AppLocalizations l10n, String? band) {
  switch ((band ?? '').trim().toUpperCase()) {
    case 'CONFIRMED_PRINTER':
      return l10n.bandConfirmedPrinter;
    case 'PRINTER_CANDIDATE':
      return l10n.bandPrinterCandidate;
    case 'UNKNOWN_DEVICE':
      return l10n.bandUnknownDevice;
    case 'NOT_A_PRINTER':
      return l10n.notAPrinter;
    default:
      return null;
  }
}

class DeviceClassificationsPanel extends StatefulWidget {
  const DeviceClassificationsPanel({super.key, required this.bridge, required this.lang, this.onPrint});
  final TolbaBridge bridge;
  final String lang;

  /// Print is offered only for a confirmed printer; the caller selects it and goes to the print flow.
  final void Function(String printerId)? onPrint;

  @override
  State<DeviceClassificationsPanel> createState() => _DeviceClassificationsPanelState();
}

class _DeviceClassificationsPanelState extends State<DeviceClassificationsPanel> {
  List<DeviceClassificationVm>? _rows;

  @override
  void initState() {
    super.initState();
    _load();
  }

  /// The host's own key list, empty when it does not send one.
  List<String> _hostKeys = const [];

  Future<void> _load() async {
    final r = await widget.bridge.getDeviceClassifications();
    // The labels come from the same payload; an empty list means an older host, not "no labels".
    final keys = await widget.bridge.getCorrectionKeys();
    if (mounted) {
      setState(() {
        _rows = r;
        _hostKeys = keys;
      });
    }
  }

  void _snack(String key) => ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(dcText(widget.lang, key))));

  Future<void> _verify(DeviceClassificationVm d) async {
    final r = await widget.bridge.verifyDevice(d.printerId);
    if (!mounted) return;
    _snack(r == null ? 'verifyUnavailable' : (r ? 'verifyOk' : 'verifyFailed'));
    await _load();
  }

  Future<void> _ignore(DeviceClassificationVm d) async {
    final ok = await widget.bridge.setDeviceIgnored(d.printerId, !d.ignored);
    if (!mounted) return;
    if (!ok) _snack('saveFailed');
    await _load();
  }

  Future<void> _why(DeviceClassificationVm d) async {
    final e = await widget.bridge.getClassificationExplanation(d.printerId);
    if (!mounted) return;
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: e == null || e.evidence.isEmpty && e.headline.isEmpty
              ? Text(dcText(widget.lang, 'noExplanation'))
              : ListView(
                  shrinkWrap: true,
                  children: [
                    Text(e.headline, style: Theme.of(ctx).textTheme.titleMedium),
                    const SizedBox(height: 12),
                    Text(dcText(widget.lang, 'evidence'), style: Theme.of(ctx).textTheme.labelLarge),
                    for (final r in e.evidence)
                      ListTile(
                        dense: true,
                        title: BidiText(r.claim),
                        subtitle: BidiText('${r.source}${r.readAtText.isEmpty ? '' : ' · ${r.readAtText}'}'),
                      ),
                    if (e.contradictions.isNotEmpty) ...[
                      const SizedBox(height: 8),
                      Text(dcText(widget.lang, 'against'), style: Theme.of(ctx).textTheme.labelLarge),
                      for (final c in e.contradictions) ListTile(dense: true, title: BidiText(c)),
                    ],
                  ],
                ),
        ),
      ),
    );
  }

  Future<void> _correct(DeviceClassificationVm d) async {
    const manual = '\u0000manual-model';
    final label = await showDialog<String>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: Text(dcText(widget.lang, 'correct')),
        children: [
          for (final k in correctionChoicesFor(_hostKeys))
            SimpleDialogOption(
                onPressed: () => Navigator.pop(ctx, k),
                child: Text(bandWord(ctx, k) ?? k)),
          SimpleDialogOption(
            key: const ValueKey('dc-enter-model'),
            onPressed: () => Navigator.pop(ctx, manual),
            child: Text(dcText(widget.lang, 'enterModel')),
          ),
        ],
      ),
    );
    if (label == null) return;
    if (label == manual) return _enterModel(d);
    // The picker's answer is a key. The share review shows a person a word, so it gets the word; a host label
    // typed nowhere else never reaches this map.
    if (!mounted) return;
    final labelWord = bandWord(context, label) ?? label;
    final ok = await widget.bridge.setDeviceCorrection(d.printerId, label);
    if (!mounted) return;
    _snack(ok ? 'savedLocally' : 'saveFailed');
    await _load();
    if (ok && mounted) {
      // 51.25: a correction the user just made can be shared with the catalog, but only after a review that shows
      // exactly what leaves and names every network fact that stays. Nothing is uploaded: this build has no server.
      final CorrectionContribution contribution = buildCorrectionContribution(<String, Object?>{
        'printerId': d.printerId,
        'modelName': d.name,
        'ip': d.ip,
        'bandLabel': d.bandLabel,
        'kindLabel': labelWord,
        'confidence': d.confidence,
        'correctedAtMs': DateTime.now().millisecondsSinceEpoch,
      });
      await showCorrectionContributionSheet(context, contribution: contribution, lang: widget.lang);
    }
  }

  Future<void> _enterModel(DeviceClassificationVm d) async {
    final model = await showDialog<String>(context: context, builder: (ctx) => _ModelDialog(lang: widget.lang));
    // A blank model is not an answer: nothing is sent and nothing changes.
    if (model == null || model.trim().isEmpty || !mounted) return;
    final ok = await widget.bridge.setDeviceManualModel(d.printerId, model);
    if (!mounted) return;
    _snack(ok ? 'savedLocally' : 'saveFailed');
    await _load();
  }

  Widget _card(DeviceClassificationVm d) {
    final lang = widget.lang;
    // Exactly one action, as the host decided. An ignored device offers only to stop ignoring it.
    Widget? primary;
    if (d.isNotPrinter) {
      primary = null; // the user said it is not a printer: no print, verify or ignore action in any state
    } else if (d.ignored) {
      primary = TextButton(onPressed: () => _ignore(d), child: Text(dcText(lang, 'unignore')));
    } else {
      switch (d.action) {
        case DeviceAction.print:
          if (widget.onPrint != null) {
            primary = FilledButton(onPressed: () => widget.onPrint!(d.printerId), child: Text(dcText(lang, 'print')));
          }
        case DeviceAction.verify:
          primary = FilledButton(onPressed: () => _verify(d), child: Text(dcText(lang, 'verify')));
        case DeviceAction.ignore:
          primary = TextButton(onPressed: () => _ignore(d), child: Text(dcText(lang, 'ignore')));
      }
    }
    return Card(
      key: ValueKey('dc-${d.printerId}'),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(d.name.isEmpty ? d.ip : d.name, style: const TextStyle(fontWeight: FontWeight.w800)),
            // 51.63: the row's word is the app's, from the band key the payload carries. An older host that
            // sends no band keeps its own label, so a row is never left wordless.
            Text(d.band == null
                ? dcText(lang, 'notClassified')
                : (bandWord(context, d.band) ?? d.bandLabel)),
            if (d.band != null) Text('${dcText(lang, 'confidence')}: ${d.confidence}'),
            // 51.15: the evidence behind the band is visible on the card, not only inside "Why". Counts come from the
            // stored verdict; a card with none stores none and shows no line.
            if (d.band != null && (d.evidenceCount > 0 || d.contradictionCount > 0))
              Text(
                '${dcText(lang, 'evidence')}: ${d.evidenceCount}  |  ${dcText(lang, 'against')}: ${d.contradictionCount}',
                key: ValueKey('dc-evidence-${d.printerId}'),
              ),
            if (d.corrected) Text(dcText(lang, 'corrected')),
            Wrap(
              spacing: 8,
              children: [
                if (primary != null) primary,
                if (d.hasExplanation) TextButton(onPressed: () => _why(d), child: Text(dcText(lang, 'why'))),
                TextButton(onPressed: () => _correct(d), child: Text(dcText(lang, 'correct'))),
              ],
            ),
          ],
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final rows = _rows;
    if (rows == null || rows.isEmpty) return const SizedBox.shrink();
    final lang = widget.lang;
    final candidates = rows.where((d) => d.isCandidate && !d.ignored && !d.isNotPrinter).toList();
    final notPrinters = rows.where((d) => d.isNotPrinter).toList();
    final unknown = rows.where((d) => !d.isNotPrinter && (!d.isCandidate && !d.isConfirmed || d.ignored)).toList();
    final confirmed = rows.where((d) => d.isConfirmed && !d.ignored && !d.isNotPrinter).toList();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(dcText(lang, 'title'), style: Theme.of(context).textTheme.titleMedium)),
        if (confirmed.isNotEmpty) ...confirmed.map(_card),
        if (candidates.isNotEmpty) ...[
          const SizedBox(height: 8),
          Text(dcText(lang, 'candidates'), style: Theme.of(context).textTheme.labelLarge),
          ...candidates.map(_card),
        ],
        if (unknown.isNotEmpty) ...[
          const SizedBox(height: 8),
          Text(dcText(lang, 'unknown'), style: Theme.of(context).textTheme.labelLarge),
          ...unknown.map(_card),
        ],
        if (notPrinters.isNotEmpty) ...[
          const SizedBox(height: 8),
          Text(dcText(lang, 'notPrinters'), style: Theme.of(context).textTheme.labelLarge),
          ...notPrinters.map(_card),
        ],
      ],
    );
  }
}

/// Owns its text controller so the controller outlives the dialog's closing animation.
class _ModelDialog extends StatefulWidget {
  const _ModelDialog({required this.lang});
  final String lang;

  @override
  State<_ModelDialog> createState() => _ModelDialogState();
}

class _ModelDialogState extends State<_ModelDialog> {
  final _ctl = TextEditingController();

  @override
  void dispose() {
    _ctl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(dcText(widget.lang, 'enterModel')),
      content: TextField(
        key: const ValueKey('dc-model-field'),
        controller: _ctl,
        autofocus: true,
        decoration: InputDecoration(hintText: dcText(widget.lang, 'modelHint')),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(dcText(widget.lang, 'cancel'))),
        FilledButton(
          key: const ValueKey('dc-model-save'),
          onPressed: () => Navigator.pop(context, _ctl.text),
          child: Text(dcText(widget.lang, 'save')),
        ),
      ],
    );
  }
}
