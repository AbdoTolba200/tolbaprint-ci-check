import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';

/// Row 4.2 (B7): what the device itself proved: firmware, technology, colour, multifunction, device type.
/// A field the host did not prove shows "not reported", never a guess.
class DerivedIdentityVm {
  const DerivedIdentityVm(this.fields);
  final Map<String, ({String value, String source})?> fields;

  static const keys = ['deviceType', 'technology', 'colour', 'multifunction', 'firmware'];

  bool get isEmpty => fields.values.every((v) => v == null);

  factory DerivedIdentityVm.fromMap(Map<dynamic, dynamic> m) {
    ({String value, String source})? f(Object? raw) {
      if (raw is! Map) return null;
      final src = '${raw['source'] ?? ''}';
      if (src.isEmpty) return null; // a value without a source is not evidence
      return (value: '${raw['value'] ?? ''}', source: src);
    }

    return DerivedIdentityVm({for (final k in keys) k: f(m[k])});
  }
}

const Map<String, Map<String, String>> _di = {
  'title': {'ar': 'ما أثبته الجهاز عن نفسه', 'en': 'What the device proved about itself'},
  'deviceType': {'ar': 'نوع الجهاز', 'en': 'Device type'},
  'technology': {'ar': 'تقنية الطباعة', 'en': 'Print technology'},
  'colour': {'ar': 'الألوان', 'en': 'Colour'},
  'multifunction': {'ar': 'متعدد الوظائف', 'en': 'Multifunction'},
  'firmware': {'ar': 'البرنامج الثابت', 'en': 'Firmware'},
  'notReported': {'ar': 'لم يُبلغ به الجهاز', 'en': 'not reported by this device'},
  'yes': {'ar': 'نعم', 'en': 'yes'},
  'source': {'ar': 'المصدر', 'en': 'source'},
};
String diText(String lang, String key) => _di[key]![lang == 'en' ? 'en' : 'ar']!;

class DerivedIdentityCard extends StatefulWidget {
  const DerivedIdentityCard({super.key, required this.bridge, required this.printerId, required this.lang});
  final TolbaBridge bridge;
  final String printerId;
  final String lang;
  @override
  State<DerivedIdentityCard> createState() => _DerivedIdentityCardState();
}

class _DerivedIdentityCardState extends State<DerivedIdentityCard> {
  DerivedIdentityVm? _id;
  @override
  void initState() {
    super.initState();
    widget.bridge.getDerivedIdentity(widget.printerId).then((v) {
      if (mounted) setState(() => _id = v);
    });
  }

  @override
  Widget build(BuildContext context) {
    final id = _id;
    // Host gave no answer at all: show nothing rather than a table of "not reported".
    if (id == null) return const SizedBox.shrink();
    final lang = widget.lang;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Semantics(header: true, child: Text(diText(lang, 'title'), style: Theme.of(context).textTheme.titleMedium)),
        for (final k in DerivedIdentityVm.keys)
          ListTile(
            dense: true,
            key: ValueKey('identity-$k'),
            title: Text(diText(lang, k)),
            subtitle: id.fields[k] == null
                ? Text(diText(lang, 'notReported'))
                : Text('${k == 'multifunction' ? diText(lang, 'yes') : id.fields[k]!.value} · ${diText(lang, 'source')}: ${id.fields[k]!.source}'),
          ),
      ],
    );
  }
}
