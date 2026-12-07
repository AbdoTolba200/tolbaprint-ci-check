import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';

/// Row 4.2 (B7): the thirteen identity fields the host derives from what the device itself
/// answered - firmware, technology, colour, multifunction, device type, manufacturer, model,
/// serial, description, MAC address, host name, connection type and IP address. Every field the
/// host proved carries the evidence it came from; a field it did not prove shows "not reported",
/// never a blank and never a guess.
class DerivedIdentityVm {
  const DerivedIdentityVm(this.fields);
  final Map<String, ({String value, String source})?> fields;

  /// The fields the device itself proved. These sit under the card's own title.
  static const deviceKeys = [
    'deviceType',
    'technology',
    'colour',
    'multifunction',
    'firmware',
    'manufacturer',
    'model',
    'serial',
    'description',
    'macAddress',
  ];

  /// The name, channel and address this app reaches the device by. The mDNS name may be the
  /// device's own advertisement, the host name may be reverse DNS, and the IP is the address this
  /// app dialled - so these are not "what the device proved" and get their own heading rather than
  /// borrowing the title's claim.
  static const reachKeys = ['hostName', 'connectionType', 'ipAddress'];

  /// Every field the payload can carry: what the device proved, then how the app reached it.
  static const keys = [...deviceKeys, ...reachKeys];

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
  'manufacturer': {'ar': 'الشركة المصنعة', 'en': 'Manufacturer'},
  'model': {'ar': 'الطراز', 'en': 'Model'},
  'serial': {'ar': 'الرقم التسلسلي', 'en': 'Serial number'},
  'description': {'ar': 'وصف الجهاز', 'en': 'Device description'},
  'macAddress': {'ar': 'عنوان MAC', 'en': 'MAC address'},
  'hostName': {'ar': 'اسم المضيف', 'en': 'Host name'},
  'connectionType': {'ar': 'نوع الاتصال', 'en': 'Connection type'},
  'ipAddress': {'ar': 'عنوان IP', 'en': 'IP address'},
  'reachTitle': {'ar': 'كيف وصل التطبيق إلى هذا الجهاز', 'en': 'How this app reached it'},
  'notReported': {'ar': 'لم يُبلغ به الجهاز', 'en': 'not reported by this device'},
  // The second section is not the device reporting anything, so its empty rows must not say the
  // device failed to report: the app simply has no address, channel or name for it.
  'notKnown': {'ar': 'غير معروف لهذا الجهاز', 'en': 'not known for this device'},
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
        for (final k in DerivedIdentityVm.deviceKeys) _fieldRow(lang, id, k, diText(lang, 'notReported')),
        // The address, the channel and the name are the app's own way of reaching this device,
        // not things the device proved, so they are not left under the title above.
        Semantics(header: true, child: Text(diText(lang, 'reachTitle'), style: Theme.of(context).textTheme.titleSmall)),
        for (final k in DerivedIdentityVm.reachKeys) _fieldRow(lang, id, k, diText(lang, 'notKnown')),
      ],
    );
  }

  /// One identity row: the value and its evidence, or the section's own not-known line.
  Widget _fieldRow(String lang, DerivedIdentityVm id, String k, String notReported) => ListTile(
        dense: true,
        key: ValueKey('identity-$k'),
        title: Text(diText(lang, k)),
        subtitle: id.fields[k] == null
            ? Text(notReported)
            : Text('${k == 'multifunction' ? diText(lang, 'yes') : id.fields[k]!.value} · ${diText(lang, 'source')}: ${id.fields[k]!.source}'),
      );
}
