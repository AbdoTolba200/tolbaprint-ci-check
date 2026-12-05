import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import '../models/device_classification.dart';

/// Rows 51.22, 51.3 and 51.17: why the core classified this device the way it did, from getClassificationExplanation.
/// The card shows only what the host answered. No answer, or an answer with nothing in a part, shows nothing for
/// that part: it never writes a reason, a source or a time the host did not send.
const Map<String, Map<String, String>> _cw = {
  'why': {'ar': 'ليه؟', 'en': 'Why?'},
  'evidence': {'ar': 'الأدلة', 'en': 'Evidence'},
  'source': {'ar': 'المصدر', 'en': 'Source'},
  'read': {'ar': 'وقت القراءة', 'en': 'Read'},
  'noSource': {'ar': 'المصدر غير مسجل', 'en': 'source not recorded'},
  'noTime': {'ar': 'وقت القراءة غير مسجل', 'en': 'read time not recorded'},
  'contradiction': {'ar': 'تناقض', 'en': 'Contradiction'},
};
String cwText(String lang, String key) => _cw[key]![lang == 'en' ? 'en' : 'ar']!;

class ClassificationWhyCard extends StatefulWidget {
  const ClassificationWhyCard({super.key, required this.bridge, required this.printerId, required this.lang});
  final TolbaBridge bridge;
  final String printerId;
  final String lang;
  @override
  State<ClassificationWhyCard> createState() => _ClassificationWhyCardState();
}

class _ClassificationWhyCardState extends State<ClassificationWhyCard> {
  ClassificationExplanationVm? _x;
  bool _open = false;

  @override
  void initState() {
    super.initState();
    widget.bridge.getClassificationExplanation(widget.printerId).then((v) {
      if (mounted) setState(() => _x = v);
    });
  }

  @override
  Widget build(BuildContext context) {
    final x = _x;
    if (x == null) return const SizedBox.shrink();
    final lang = widget.lang;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (x.headline.trim().isNotEmpty) ...[
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: TextButton.icon(
              key: const ValueKey('classification-why-button'),
              onPressed: () => setState(() => _open = !_open),
              icon: const Icon(Icons.help_outline),
              label: Text(cwText(lang, 'why')),
            ),
          ),
          if (_open)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12),
              child: Text(x.headline, key: const ValueKey('classification-why-text')),
            ),
        ],
        if (x.evidence.isNotEmpty) ...[
          const SizedBox(height: 8),
          Semantics(header: true, child: Text(cwText(lang, 'evidence'), style: Theme.of(context).textTheme.titleSmall)),
          for (var i = 0; i < x.evidence.length; i++)
            ListTile(
              dense: true,
              key: ValueKey('classification-evidence-$i'),
              title: Text(x.evidence[i].claim),
              subtitle: Text(
                '${cwText(lang, 'source')}: ${x.evidence[i].source.isEmpty ? cwText(lang, 'noSource') : x.evidence[i].source}'
                ' · ${cwText(lang, 'read')}: ${x.evidence[i].readAtText.isEmpty ? cwText(lang, 'noTime') : x.evidence[i].readAtText}',
              ),
            ),
        ],
        for (var i = 0; i < x.contradictions.length; i++)
          if (x.contradictions[i].trim().isNotEmpty)
            Padding(
              key: ValueKey('classification-contradiction-$i'),
              padding: const EdgeInsets.only(top: 4),
              child: Text('${cwText(lang, 'contradiction')}: ${x.contradictions[i]}'),
            ),
      ],
    );
  }
}
