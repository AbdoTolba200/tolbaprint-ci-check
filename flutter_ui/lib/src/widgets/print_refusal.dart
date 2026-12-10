import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/network_trust.dart';
import '../models/office_note_text.dart';
// Prefixed: this file has its own refusalText for its own dialog table, and the job-settings wording
// is a different table for a different job.
import '../models/refusal_vocabulary.dart' as vocab;
import 'network_trust_gate.dart';

/// Refusals the host makes before anything reaches the printer. Both mean NOTHING WAS SENT, and the
/// text says so. The words never promise a fix: the user picks one.
const String networkNotConfirmedCode = 'NETWORK_NOT_CONFIRMED';
const String printerSendsFrozenCode = 'PRINTER_SENDS_FROZEN';

const Map<String, Map<String, String>> _refusal = {
  'plainTitle': {'ar': 'لم يُرسل المستند: الاتصال غير مشفّر', 'en': 'Not sent: the connection is not encrypted'},
  'plainBody': {
    'ar': 'هذه الطابعة تستقبل المستندات عبر اتصال غير مشفّر (ipp://)، فيمكن لأي جهاز على الشبكة قراءة المستند أثناء إرساله. لم يُرسل شيء.',
    'en': 'This printer takes documents over an unencrypted connection (ipp://), so any device on the network could read the document while it is sent. Nothing was sent.',
  },
  'plainUseIpps': {'ar': 'سأستخدم IPPS', 'en': 'I will use IPPS'},
  'plainAllow': {'ar': 'أرسل بدون تشفير لهذه الطابعة', 'en': 'Send unencrypted to this printer'},
  'plainAllowNote': {
    'ar': 'يسري على هذه الطابعة فقط ويمكنك إيقافه من تفاصيل الطابعة.',
    'en': 'Applies to this printer only. You can turn it off in the printer details.',
  },
  'netTitle': {'ar': 'لم يُرسل المستند: الشبكة غير مؤكدة', 'en': 'Not sent: the network is not confirmed'},
  'netBody': {
    'ar': 'لم تؤكد بعد أنك تثق في هذه الشبكة، فلم يُرسل شيء إلى الطابعة.',
    'en': 'You have not confirmed this network yet, so nothing was sent to the printer.',
  },
  'netConfirm': {'ar': 'تأكيد الشبكة', 'en': 'Confirm this network'},
  'frozenTitle': {'ar': 'لم يُرسل المستند: الإرسال إلى هذه الطابعة متوقف', 'en': 'Not sent: sending to this printer is paused'},
  'frozenBody': {
    'ar': 'الإرسال إلى هذه الطابعة متوقف حاليًا ولم يُرسل شيء. يمكنك رفع الإيقاف إن كنت متأكدًا.',
    'en': 'Sending to this printer is paused and nothing was sent. You can lift the pause if you are sure.',
  },
  'frozenLift': {'ar': 'رفع الإيقاف', 'en': 'Lift the pause'},
  'close': {'ar': 'إغلاق', 'en': 'Close'},
  'encrypted': {'ar': 'أُرسل عبر اتصال مشفّر', 'en': 'Sent over an encrypted connection'},
  'toggleTitle': {'ar': 'السماح بالإرسال بدون تشفير', 'en': 'Allow unencrypted sending'},
  'toggleBody': {
    'ar': 'عند التفعيل تُرسل المستندات إلى هذه الطابعة عبر ipp:// دون تشفير، ويمكن لأي جهاز على الشبكة قراءتها. الأفضل استخدام IPPS إن كانت الطابعة تدعمه.',
    'en': 'When on, documents go to this printer over ipp:// with no encryption, and any device on the network could read them. IPPS is better if the printer supports it.',
  },
  'toggleFailed': {'ar': 'تعذر حفظ الاختيار.', 'en': 'The choice could not be saved.'},
};

String refusalText(String lang, String key) => _refusal[key]![lang == 'en' ? 'en' : 'ar']!;

/// The host refusal code in a submit error or result, or null when it is something else.
String? printRefusalCodeOf(Object? errorOrResult) {
  String? code;
  if (errorOrResult is PlatformException) {
    code = errorOrResult.code;
    if (code != plaintextBlockedCode && code != networkNotConfirmedCode && code != printerSendsFrozenCode) {
      code = errorOrResult.message;
    }
  } else if (errorOrResult is Map) {
    code = '${errorOrResult['errorCode'] ?? errorOrResult['code'] ?? errorOrResult['error'] ?? ''}';
  } else {
    code = '$errorOrResult';
  }
  if (code == null) return null;
  if (code.contains(plaintextBlockedCode)) return plaintextBlockedCode;
  if (code.contains(networkNotConfirmedCode)) return networkNotConfirmedCode;
  if (code.contains(printerSendsFrozenCode)) return printerSendsFrozenCode;
  return null;
}

/// Shows the refusal. Returns true when the user changed something that makes a retry sensible
/// (allowed unencrypted for this printer, or confirmed the network). It never retries by itself.
Future<bool> showPrintRefusal(
  BuildContext context,
  TolbaBridge bridge, {
  required String code,
  required String printerId,
  required String lang,
}) async {
  if (code == networkNotConfirmedCode) {
    final go = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(refusalText(lang, 'netTitle')),
        content: Text(refusalText(lang, 'netBody')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(refusalText(lang, 'close'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: Text(refusalText(lang, 'netConfirm'))),
        ],
      ),
    );
    if (go != true || !context.mounted) return false;
    return ensureNetworkTrusted(context, bridge, lang);
  }
  if (code == printerSendsFrozenCode) {
    final lift = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(refusalText(lang, 'frozenTitle')),
        content: Text(refusalText(lang, 'frozenBody')),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(refusalText(lang, 'close'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: Text(refusalText(lang, 'frozenLift'))),
        ],
      ),
    );
    if (lift != true) return false;
    final ok = await bridge.unfreezePrinterSends(printerId);
    if (!ok && context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(refusalText(lang, 'toggleFailed'))));
    }
    return ok;
  }
  if (code == plaintextBlockedCode) {
    final allow = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(refusalText(lang, 'plainTitle')),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(refusalText(lang, 'plainBody')),
            const SizedBox(height: 8),
            Text(refusalText(lang, 'plainAllowNote')),
          ],
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: Text(refusalText(lang, 'plainUseIpps'))),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: Text(refusalText(lang, 'plainAllow'))),
        ],
      ),
    );
    if (allow != true) return false;
    final saved = await bridge.setPrinterPlaintextAllowance(printerId, true);
    if (!(saved.ok && saved.allowed) && context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(refusalText(lang, 'toggleFailed'))));
      return false;
    }
    return saved.ok && saved.allowed;
  }
  return false;
}

/// One line for a finished print: how the document travelled. Null when the host said nothing,
/// so nothing is claimed.
String? transportLine(Map<String, dynamic> submitResult, String lang) {
  final enc = submitResult['transportEncrypted'];
  final note = '${submitResult['transportNote'] ?? ''}'.trim();
  if (enc == true) return refusalText(lang, 'encrypted');
  // The host says false with an empty note when it has no record; only a note proves a user-chosen plaintext send.
  if (enc == false && note.isNotEmpty) return note;
  return null;
}

/// Per-printer switch for the printer details screen. Reads the stored choice from the host and
/// shows "unavailable" copy by hiding itself when the host cannot answer.
class PlaintextAllowanceTile extends StatefulWidget {
  const PlaintextAllowanceTile({super.key, required this.bridge, required this.printerId, required this.lang});
  final TolbaBridge bridge;
  final String printerId;
  final String lang;

  @override
  State<PlaintextAllowanceTile> createState() => _PlaintextAllowanceTileState();
}

class _PlaintextAllowanceTileState extends State<PlaintextAllowanceTile> {
  PlaintextAllowanceVm? _state;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    widget.bridge.getPrinterPlaintextAllowance(widget.printerId).then((v) {
      if (mounted) setState(() => _state = v);
    });
  }

  Future<void> _set(bool v) async {
    setState(() => _busy = true);
    final r = await widget.bridge.setPrinterPlaintextAllowance(widget.printerId, v);
    if (!mounted) return;
    setState(() {
      _busy = false;
      if (r.ok) _state = r;
    });
    if (!r.ok) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(refusalText(widget.lang, 'toggleFailed'))));
    }
  }

  @override
  Widget build(BuildContext context) {
    final s = _state;
    if (s == null || !s.ok) return const SizedBox.shrink();
    return SwitchListTile(
      key: const ValueKey('plaintext-allowance'),
      title: Text(refusalText(widget.lang, 'toggleTitle')),
      subtitle: Text(refusalText(widget.lang, 'toggleBody')),
      value: s.allowed,
      onChanged: _busy ? null : _set,
    );
  }
}


/// Codes the host sends when it refused BEFORE opening a connection, so nothing was sent. Anything not
/// listed here is NOT claimed to be unsent: the caller keeps its "may have printed" line.
const Set<String> notSentCodes = {
  'PRINT_DECISION_CHANGED',
  'JOB_SETTINGS_REFUSED',
  'PRINTER_UNIDENTIFIED',
  'PRINTER_NOT_FOUND',
  'NO_SOURCE_SELECTED',
  'CAPABILITIES_UNKNOWN',
};

const Map<String, Map<String, String>> _notSent = {
  'prefix': {'ar': 'لم يُرسل شيء إلى الطابعة. ', 'en': 'Nothing was sent to the printer. '},
  'PRINTER_UNIDENTIFIED': {'ar': 'لم تُحدَّد الطابعة. اختر الطابعة ثم اطبع مرة أخرى.', 'en': 'The printer is not identified. Choose the printer and print again.'},
  'PRINTER_NOT_FOUND': {'ar': 'لم تعد الطابعة موجودة في القائمة.', 'en': 'The printer is no longer in the list.'},
  'NO_SOURCE_SELECTED': {'ar': 'لم يُختر ملف للطباعة.', 'en': 'No file is selected to print.'},
  'CAPABILITIES_UNKNOWN': {'ar': 'لم تُقرأ إمكانيات الطابعة بعد. حدّث الطابعة ثم أعد المحاولة.', 'en': 'The printer capabilities have not been read yet. Refresh the printer and try again.'},
  'PRINT_DECISION_CHANGED': {'ar': 'تغيّر شيء في الطابعة منذ آخر شاشة.', 'en': 'Something about the printer changed since the last screen.'},
  'JOB_SETTINGS_REFUSED': {'ar': 'إعدادات المهمة غير مقبولة.', 'en': 'The job settings were refused.'},
};

/// A visible line for a refusal that provably sent nothing. The host message is added when there is one,
/// because it carries the specific reason (for example the limit the printer reported).
///
/// [JOB_SETTINGS_REFUSED] is the exception: the host sends that one as a key, or as a key and a sentence
/// written in the host's own language ("SCALING_UNSUPPORTED: the printer did not report the X scaling
/// mode."). Showing that sentence under an Arabic prefix is how a screen that says it speaks two
/// languages ends up speaking one, so the key is read out of it and worded from the app's own table,
/// with [params] filling it in.
String notSentText(
  String lang,
  String code,
  {String hostMessage = '', Map<String, String> params = const <String, String>{}}) {
  final l = lang == 'en' ? 'en' : 'ar';
  final base = _notSent[code]?[l] ?? '';
  final msg = hostMessage.trim();
  final key = code == 'JOB_SETTINGS_REFUSED' ? vocab.refusalKeyIn(msg) : null;
  final detail = key != null
      ? vocab.refusalText(l, key, params: params)
      : (msg.isNotEmpty && !msg.startsWith(code) ? msg : base);
  return '${_notSent['prefix']![l]}${detail.isEmpty ? base : detail}'.trim();
}

/// The params that came with a refusal on a [PlatformException] or a result map, or no params. The host
/// puts them in `details['params']` on the exception and under `params` in the result map.
Map<String, String> notSentParamsOf(Object? errorOrResult) {
  if (errorOrResult is PlatformException) {
    final d = errorOrResult.details;
    return vocab.refusalParamsOf(d is Map ? d['params'] : null);
  }
  if (errorOrResult is Map) return vocab.refusalParamsOf(errorOrResult['params']);
  return const <String, String>{};
}

/// The not-sent code in a PlatformException or result map, or null.
String? notSentCodeOf(Object? errorOrResult) {
  String? c;
  if (errorOrResult is PlatformException) {
    c = errorOrResult.code;
  } else if (errorOrResult is Map) {
    c = '${errorOrResult['error'] ?? errorOrResult['code'] ?? ''}';
  }
  return (c != null && notSentCodes.contains(c)) ? c : null;
}

/// Said when the engine sent over a different protocol than the one the user chose.
String protocolFallbackText(String lang, String chosen, String used) => lang == 'en'
    ? 'Sent using $used instead of $chosen, because the printer did not take $chosen.'
    : 'أُرسلت المهمة عبر $used بدل $chosen لأن الطابعة لم تقبل $chosen.';

/// 8.53: an Office refusal in the language the app is speaking, from the key and the values the host
/// sent with the error, or null when this error names no key.
///
/// The host used to send only its own Arabic sentence, so a reader of English met an Arabic paragraph
/// at the moment they were told no. The sentence is worded here from the same table the Office note
/// already uses; a host that names no key keeps its own words, because a missing key is not a licence
/// to invent one.
///
/// The host puts them in `details['noteKey']` and `details['noteParams']`, the same two names the
/// pre-flight Office answer already uses on the success path, so one set of names serves both.
///
/// This words the refusal and nothing else. It does not touch [notSentCodes]: "nothing was sent to the
/// printer" is a claim about the printer, and a refused Office file moves it only with its own patch.
String? officeRefusalTextFromError(String lang, Object? error) {
  if (error is! PlatformException) return null;
  final details = error.details;
  if (details is! Map) return null;
  final key = '${details['noteKey'] ?? ''}';
  if (key.isEmpty) return null;
  final raw = details['noteParams'];
  final params = <String, String>{};
  if (raw is Map) {
    raw.forEach((name, value) => params['$name'] = '$value');
  }
  return OfficeNoteText.forNote(lang, key, params);
}
