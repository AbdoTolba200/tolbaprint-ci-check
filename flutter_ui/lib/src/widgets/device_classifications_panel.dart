import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/device_classification.dart';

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
};

String dcText(String lang, String key) => _dc[key]![lang == 'en' ? 'en' : 'ar']!;

/// The classification labels the user may pick (51.24). The host validates them; a label it does not know is refused.
const List<String> correctionLabelChoices = ['طابعة مؤكدة', 'جهاز محتمل', 'جهاز غير معروف'];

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

  Future<void> _load() async {
    final r = await widget.bridge.getDeviceClassifications();
    if (mounted) setState(() => _rows = r);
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
                        title: Text(r.claim),
                        subtitle: Text('${r.source}${r.readAtText.isEmpty ? '' : ' · ${r.readAtText}'}'),
                      ),
                    if (e.contradictions.isNotEmpty) ...[
                      const SizedBox(height: 8),
                      Text(dcText(widget.lang, 'against'), style: Theme.of(ctx).textTheme.labelLarge),
                      for (final c in e.contradictions) ListTile(dense: true, title: Text(c)),
                    ],
                  ],
                ),
        ),
      ),
    );
  }

  Future<void> _correct(DeviceClassificationVm d) async {
    final label = await showDialog<String>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: Text(dcText(widget.lang, 'correct')),
        children: [for (final l in correctionLabelChoices) SimpleDialogOption(onPressed: () => Navigator.pop(ctx, l), child: Text(l))],
      ),
    );
    if (label == null) return;
    final ok = await widget.bridge.setDeviceCorrection(d.printerId, label);
    if (!mounted) return;
    if (!ok) _snack('saveFailed');
    await _load();
  }

  Widget _card(DeviceClassificationVm d) {
    final lang = widget.lang;
    // Exactly one action, as the host decided. An ignored device offers only to stop ignoring it.
    Widget? primary;
    if (d.ignored) {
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
            Text(d.band == null ? dcText(lang, 'notClassified') : d.bandLabel),
            if (d.band != null) Text('${dcText(lang, 'confidence')}: ${d.confidence}'),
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
    final candidates = rows.where((d) => d.isCandidate && !d.ignored).toList();
    final unknown = rows.where((d) => !d.isCandidate && !d.isConfirmed || d.ignored).toList();
    final confirmed = rows.where((d) => d.isConfirmed && !d.ignored).toList();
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
      ],
    );
  }
}
