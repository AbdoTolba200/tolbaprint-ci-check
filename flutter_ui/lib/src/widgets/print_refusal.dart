import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../bridge/tolba_bridge.dart';
import '../models/network_trust.dart';
import '../models/document_identity_words.dart';
import '../models/office_note_text.dart';
import 'secure_print_strings.dart';
import 'undo_hold_strings.dart';
// Prefixed: this file has its own refusalText for its own dialog table, and the job-settings wording
// is a different table for a different job.
import '../models/refusal_vocabulary.dart' as vocab;
import 'network_trust_gate.dart';

/// Refusals the host makes before anything reaches the printer. Both mean NOTHING WAS SENT, and the
/// text says so. The words never promise a fix: the user picks one.
const String networkNotConfirmedCode = 'NETWORK_NOT_CONFIRMED';
const String printerSendsFrozenCode = 'PRINTER_SENDS_FROZEN';

/// Row 51.123: the printer answered a Print-Job with an error status and refused it. The code is the bridge's, and the
/// RFC 8011 keyword travels in the details, so the reason is worded here instead of the job being called an
/// unknown outcome. A job the device refused is not a job whose fate is unknown: the first means the person
/// fixes what the printer named, the second means they walk to the printer and look.
const String printerRejectedCode = 'PRINTER_REJECTED';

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


/// C6: the send was deferred, not refused - the job is still waiting on its hold.
///
/// Deliberately not in [notSentCodes] and not in the refusal table: a deferral is not a refusal, and a reader who
/// found it in that table would treat the two as one thing. The sentence says the app is doing what it was told -
/// nothing was sent, nothing failed, and the job goes by itself when the hold releases. It must not say "try
/// again", because there is nothing for the person to do.
const String kHoldStillWaitingCode = 'HOLD_STILL_WAITING';

String holdStillWaitingText(String lang) => lang == 'en'
    ? 'The job is still waiting on its hold. Nothing was sent, and it will go by itself when the hold releases.'
    : 'المهمة ما زالت في انتظار شرطها، ولم يُرسل شيء. سترسل من تلقاء نفسها حين يتحقق الشرط.';

/// 51.71: the four Office refusals, by the code the host publishes (BridgeErrors.OFFICE_*). Each means
/// the app refused the file itself, so nothing was sent - a fact the sentence must carry even when the
/// key that would name the exact case did not travel with it.
const Set<String> kOfficeRefusalCodes = {
  'NO_EXTRACTOR_FOR',
  'POLICY_REFUSES_TEXT_ONLY',
  'TEXT_ROUTE_NOT_APPROVED',
  'NO_TEXT_IN',
};

/// The sentence for an Office refusal whose exact case is not named, in the screen's language.
String officeRefusalFamilyText(String lang) => lang == 'en'
    ? 'The app refused this Office file, so it was not sent. Save it as PDF or as a modern format, then print again.'
    : 'رفض التطبيق ملف Office هذا فلم يُرسل. احفظه بصيغة PDF أو بصيغة حديثة، ثم اطبع مرة أخرى.';

/// Codes the host sends when it refused BEFORE opening a connection, so nothing was sent. Anything not
/// listed here is NOT claimed to be unsent: the caller keeps its "may have printed" line.
const Set<String> notSentCodes = {
  'PRINT_DECISION_CHANGED',
  'JOB_SETTINGS_REFUSED',
  'PRINTER_UNIDENTIFIED',
  'PRINTER_NOT_FOUND',
  'NO_SOURCE_SELECTED',
  'CAPABILITIES_UNKNOWN',
  // 51.71 / 19.18: the app's own refusals (PrintRefusal.kt). Each is a decision the app made before a
  // connection was opened, so each belongs in the not-sent family - and each needs a sentence here,
  // because a code in this set with no row in _notSent below is a refusal that renders as a prefix and
  // nothing after it.
  'NO_PROTOCOL_KNOWN',
  'PAPER_PREFLIGHT',
  'SECURE_PRINT',
  'PAYLOAD_EMPTY',
  'PAYLOAD_TOO_LARGE',
  'ROTATION',
  // 51.69 / 51.70: the document-identity refusal. Nothing was sent: the host refused the job because
  // the file it rendered is not the document it was asked for. Its sentence lives in
  // document_identity_words.dart, worded there for the job row, and is reused here rather than copied.
  'DOCUMENT_PAGES_MISSING',
  // The document never became bytes: nothing was planned, sent or recorded. Its own wire code, because
  // DOCUMENT_UNREADABLE in the identity family means the opposite - that PDF could not be read well enough
  // to count its pages, and the job printed anyway. One string for both would let the screen say a job
  // printed when nothing had left the app.
  'DOCUMENT_UNREADABLE_BEFORE_SEND',
  // C4: the submit door was handed a plan with no prepared document. Nothing was sent, so this is the other
  // code that must never fall through to the "may have printed" line.
  'NO_DOCUMENT_TO_SEND',
};

const Map<String, Map<String, String>> _notSent = {
  'prefix': {'ar': 'لم يُرسل شيء إلى الطابعة. ', 'en': 'Nothing was sent to the printer. '},
  'PRINTER_UNIDENTIFIED': {'ar': 'لم تُحدَّد الطابعة. اختر الطابعة ثم اطبع مرة أخرى.', 'en': 'The printer is not identified. Choose the printer and print again.'},
  'PRINTER_NOT_FOUND': {'ar': 'لم تعد الطابعة موجودة في القائمة.', 'en': 'The printer is no longer in the list.'},
  'NO_SOURCE_SELECTED': {'ar': 'لم يُختر ملف للطباعة.', 'en': 'No file is selected to print.'},
  'CAPABILITIES_UNKNOWN': {'ar': 'لم تُقرأ إمكانيات الطابعة بعد. حدّث الطابعة ثم أعد المحاولة.', 'en': 'The printer capabilities have not been read yet. Refresh the printer and try again.'},
  'PRINT_DECISION_CHANGED': {'ar': 'تغيّر شيء في الطابعة منذ آخر شاشة.', 'en': 'Something about the printer changed since the last screen.'},
  'JOB_SETTINGS_REFUSED': {'ar': 'إعدادات المهمة غير مقبولة.', 'en': 'The job settings were refused.'},
  // 19.18: one sentence per code the app can refuse with, in both languages. Arabic follows the
  // convention of the rest of the file (Egyptian-friendly MSA, marked for native review, not final copy).
  'NO_PROTOCOL_KNOWN': {
    'ar': 'لم تُعرف طريقة اتصال تعمل مع هذه الطابعة، فلم تُرسل المهمة.',
    'en': 'No working connection method was found for this printer, so the job was not sent.',
  },
  'PAPER_PREFLIGHT': {
    'ar': 'الطابعة تُبلغ عن مشكلة في الورق أو أن الدرج المختار فارغ، فلم تُرسل المهمة.',
    'en': 'The printer reports a paper problem, or the chosen tray is empty, so the job was not sent.',
  },
  'SECURE_PRINT': {
    'ar': 'الطباعة الآمنة مطلوبة والطابعة لا تستطيعها عبر هذه الطريقة، فلم تُرسل المهمة.',
    'en': 'Secure print was required and this printer cannot do it over this connection, so the job was not sent.',
  },
  'PAYLOAD_EMPTY': {
    'ar': 'لم يكن هناك ما يُرسل.',
    'en': 'There was nothing to send.',
  },
  'PAYLOAD_TOO_LARGE': {
    'ar': 'المستند أكبر من الحد الذي تحمله طريقة الاتصال هذه، فلم تُرسل المهمة.',
    'en': 'The document is larger than this connection can carry, so the job was not sent.',
  },
  'ROTATION': {
    'ar': 'هذا النوع من الملفات لا يستطيع تدوير الصفحات كما طُلب، فلم تُرسل المهمة.',
    'en': 'This file format cannot rotate the pages as asked, so the job was not sent.',
  },
  'DOCUMENT_UNREADABLE_BEFORE_SEND': {
    'ar': 'لم يستطع التطبيق قراءة الملف، فلم تُرسل المهمة.',
    'en': 'The app could not read the document, so the job was not sent.',
  },
  'NO_DOCUMENT_TO_SEND': {
    'ar': 'لم يكن هناك مستند جاهز للإرسال، فلم تُرسل المهمة.',
    'en': 'No document was ready to send, so the job was not sent.',
  },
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
  final String detail;
  if (key != null) {
    detail = vocab.refusalText(l, key, params: params);
  } else if (code == 'DOCUMENT_PAGES_MISSING') {
    // The one not-sent code whose sentence is not in this file's own table: it belongs to the
    // document-identity family, and printFailureWords words it from that table too. Without this branch the
    // line was the prefix and nothing else, which is a person told that nothing was sent and not why.
    detail = documentIdentityWarning(l, code, params: params) ?? base;
  } else {
    detail = (msg.isNotEmpty && !msg.startsWith(code)) ? msg : base;
  }
  return '${_notSent['prefix']![l]}${detail.isEmpty ? base : detail}'.trim();
}

/// The params that came with a refusal on a [PlatformException] or a result map, or no params. The host
/// puts them in `details['params']` on the exception and under `params` in the result map.
Map<String, String> notSentParamsOf(Object? errorOrResult) {
  if (errorOrResult is PlatformException) {
    final d = errorOrResult.details;
    if (d is! Map) return const <String, String>{};
    // 51.70: an Office refusal carries its values under noteParams, beside noteKey - not under the
    // "params" the job-settings refusal uses. Reading only "params" left the sentence's {ext} empty,
    // so the refusal named no format at all.
    final office = d['noteParams'];
    if (office is Map) {
      final out = <String, String>{};
      office.forEach((k, v) => out['$k'] = '$v');
      if (out.isNotEmpty) return out;
    }
    return vocab.refusalParamsOf(d['params']);
  }
  if (errorOrResult is Map) {
    final office = errorOrResult['noteParams'];
    if (office is Map) {
      final out = <String, String>{};
      office.forEach((k, v) => out['$k'] = '$v');
      if (out.isNotEmpty) return out;
    }
    return vocab.refusalParamsOf(errorOrResult['params']);
  }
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

/// What a failed submit says, and the only place that decides whether it may have printed.
///
/// 51.71 / 51.69 / 51.70 / 19.18 are this one function. Before it, the confirm screen kept five
/// hand-written lists and answered anything not on them with one generic line: an Office refusal that
/// arrived as a submit response (key and params, no throw) fell through all five and was worded as
/// "may have printed, ask the printer" - a wrong sentence, not a missing one. A code added to the host
/// after those lists were written had no way to reach the screen at all.
///
/// The order below is the contract: a code this build has words for always gets them, and the
/// "may have printed" line is only ever reached by a code nothing here knows. Adding a code means
/// adding it here, not adding a sixth list on the screen that shadows this one.
class PrintFailureWords {
  const PrintFailureWords(
    this.text, {
    this.mayHavePrinted = false,
    this.needsPrinterAck = false,
    this.refusalDialogCode = '',
  });

  /// The sentence the person reads. Empty only when [refusalDialogCode] is set: that failure is
  /// answered by the screen's own dialog, which words itself.
  final String text;

  /// True only when nothing proves the job did not print. The screen asks about the printer before the
  /// next Print when this is true.
  final bool mayHavePrinted;

  final bool needsPrinterAck;

  /// A B4 refusal (plaintext document, network not confirmed, printer sends frozen) that the screen
  /// answers with its own dialog, because it carries a choice rather than only a sentence.
  final String refusalDialogCode;
}

/// The one resolution. [errorOrResult] is a submit response map or the exception a call threw.
PrintFailureWords printFailureWords(String lang, Object? errorOrResult) {
  final l = lang == 'en' ? 'en' : 'ar';
  final code = _failureCode(errorOrResult);
  final params = notSentParamsOf(errorOrResult);
  final hostMessage = _hostMessageOf(errorOrResult);

  // 1. A document-identity refusal. Only DOCUMENT_PAGES_MISSING is a refusal - the other three codes in
  //    that table are warnings about a job that printed - so only it is worded here, and with the
  //    not-sent prefix, because the host refused before anything left.
  if (code == 'DOCUMENT_PAGES_MISSING') {
    final sentence =
        documentIdentityWarning(l, code, params: params) ?? documentIdentityFallback(l);
    return PrintFailureWords('${_notSent['prefix']![l]}$sentence');
  }
  // 1b. The rest of that family are warnings about a job that printed (a page on other paper, bytes that
  //     changed, a PDF nobody could count, a framework that never said which pages were chosen). They get
  //     their sentence and NO not-sent prefix: "nothing was sent" would be false for every one of them, and
  //     the sentence already says what happened. The same table, not a second set of words.
  if (hasDocumentIdentityWording(code) && code != 'DOCUMENT_UNREADABLE_BEFORE_SEND') {
    final sentence =
        documentIdentityWarning(l, code, params: params) ?? documentIdentityFallback(l);
    return PrintFailureWords(sentence, mayHavePrinted: true, needsPrinterAck: true);
  }

  // 2. An Office refusal that names its key: worded from the app's own table, never from the host's
  //    Arabic sentence. 51.70: it also says what was not sent, which it did not before.
  final officeKey = _officeKeyOf(errorOrResult);
  if (officeKey.isNotEmpty) {
    final sentence = (OfficeNoteText.forNote(l, officeKey, params) ?? '').trim();
    if (sentence.isNotEmpty) {
      return PrintFailureWords('${_notSent['prefix']![l]}$sentence');
    }
  }

  // 2a. 51.71: an Office refusal that arrived with its code and no note key. The undo-hold path carries
  //     the failure as a code, not as the noteKey/params pair, so the branch above cannot word it - and
  //     without this it fell through to the last branch and was worded as a job that may have printed.
  //     Every one of these codes means the app refused the file before it opened a connection.
  if (kOfficeRefusalCodes.contains(code)) {
    return PrintFailureWords('${_notSent['prefix']![l]}${officeRefusalFamilyText(l)}');
  }

  // 2b. 51.69: a plan the host refused before it sent anything. The response is error
  //     PRINT_SETTINGS_INCOMPATIBLE with the refusal itself carried under review.refusal - a reason key
  //     plus a flat param map - so the sentence is worded here from that key and the codes it names, never
  //     from the host's message, which is Arabic whichever language the screen is speaking. Nothing was
  //     sent: the host answers this before the plan is built, which is why it must not reach the "may have
  //     printed" line at the bottom of this function. It is deliberately not a member of notSentCodes: its
  //     sentence carries the finding codes, and notSentText substitutes nothing.
  if (code == 'PRINT_SETTINGS_INCOMPATIBLE') {
    final refusal = _planRefusalOf(errorOrResult);
    final reason = '${refusal?['reason'] ?? ''}'.trim();
    final codes = _planRefusalCodes(refusal?['params']);
    // A reason this build has no words for falls back to the one key it does know, rather than to the
    // vocabulary's "a setting was not accepted" line: the refusal is about the plan, not about one setting.
    final key = reason.isNotEmpty && vocab.hasRefusalWording(reason) ? reason : 'PLAN_INCOMPATIBLE';
    final sentence = vocab.refusalText(l, key, params: <String, String>{'codes': codes.join(', ')});
    return PrintFailureWords('${_notSent['prefix']![l]}$sentence');
  }

  // 2c. Row 51.123: the printer refused the job. Before this branch it fell to the last one and was worded as an
  //     unknown outcome, so the person was sent to check a printer that had answered and had said why.
  //     The sentence names the reason the printer gave, worded from the table below rather than shown as
  //     the host's prose, and whether anything can have printed comes from the keyword's own family:
  //     client-error-* is the printer refusing the request, server-error-* is the printer failing to
  //     carry it out, which this side cannot tell apart from "some paper came out".
  if (_ownCodeOf(errorOrResult) == printerRejectedCode) {
    final rejected = printerRejectedFactsOf(errorOrResult);
    final reason = printerRejectedReasonText(l, rejected?.keyword ?? '');
    final beforePrint = rejected?.rejectedBeforePrint ?? false;
    final String sentence;
    if (reason.isEmpty) {
      sentence = rejected == null
          ? (l == 'en'
              ? 'The printer refused the job. Check its panel before sending again.'
              : 'رفضت الطابعة المهمة. تحقّق من لوحتها قبل الإعادة.')
          : (l == 'en'
              ? 'The printer refused the job ($reason). Check its panel before sending again.'
              : 'رفضت الطابعة المهمة ($reason). تحقّق من لوحتها قبل الإعادة.');
    } else if (beforePrint) {
      sentence = l == 'en'
          ? 'The printer refused the job: $reason. Nothing was printed.'
          : 'رفضت الطابعة المهمة: $reason. لم تُطبع أي صفحة.';
    } else {
      sentence = l == 'en'
          ? 'The printer refused the job: $reason. Pages may already have come out, so check the printer '
              'before sending again.'
          : 'رفضت الطابعة المهمة: $reason. قد تكون صفحات خرجت، فتحقّق من الطابعة قبل الإعادة.';
    }
    // Only the family that proves nothing printed lifts the acknowledgement. Everything else keeps it:
    // an unknown fate is the one thing this branch must not claim to know.
    return PrintFailureWords(sentence,
        mayHavePrinted: !beforePrint, needsPrinterAck: !beforePrint);
  }

  // 3. A code in the not-sent family: provably nothing left the app.
  if (notSentCodes.contains(code)) {
    return PrintFailureWords(
      notSentText(l, code,
          hostMessage: _hostMessageNeverShown.contains(code) ? '' : hostMessage,
          params: params),
    );
  }

  // 3b. C6: the host deferred the job because its hold has not released. Nothing was sent and nothing
  //     failed - the job goes by itself when the condition is met - so it is worded as the deferral it is.
  //     Without this branch it fell through to the last one and was reported as a job that MAY HAVE
  //     PRINTED, which sends the person to check a printer nothing was sent to.
  if (code == kHoldStillWaitingCode) {
    return PrintFailureWords(holdStillWaitingText(l));
  }

  // 4. The B4 refusals: the screen's dialog carries their choice, so it is named here rather than worded.
  if (code == plaintextBlockedCode ||
      code == networkNotConfirmedCode ||
      code == printerSendsFrozenCode) {
    return PrintFailureWords('', refusalDialogCode: code);
  }

  // 5. Secure print refused before dispatch: nothing was sent.
  if (kSecurePrintRefusalCodes.contains(code)) {
    return PrintFailureWords(securePrintErrorText(l, code));
  }

  // 6. The one failure known to mean the job may have printed and the engine does not know.
  if (code == 'OUTCOME_UNCERTAIN') {
    return PrintFailureWords(undoHoldText(l, 'outcomeUncertain'),
        mayHavePrinted: true, needsPrinterAck: true);
  }

  // 7. Refused before the engine did anything with the request: nothing was sent.
  if (code == 'INVALID_REQUEST_TRACE_ID') {
    return PrintFailureWords(undoHoldText(l, 'submitNotSent'));
  }

  // 8. Nothing here knows this code. Said plainly: it may have printed, and the app cannot say why. The
  //    code and the host message stay in the log for a bug report and are never put on screen.
  return PrintFailureWords(undoHoldText(l, 'submitUnconfirmed'),
      mayHavePrinted: true, needsPrinterAck: true);
}

/// The refusal a submit response carries under review.refusal, or null when it carries none.
///
/// 51.69: the host hands the whole review back with a refused submit, so the key and its params are already
/// on this side. Reading them here is what lets the refusal be worded instead of quoted.
Map<dynamic, dynamic>? _planRefusalOf(Object? errorOrResult) {
  if (errorOrResult is! Map) return null;
  final review = errorOrResult['review'];
  if (review is! Map) return null;
  final refusal = review['refusal'];
  return refusal is Map ? refusal : null;
}

/// The finding codes a refusal's params name, in the order the host wrote them.
///
/// The same shape SubmitRefusalVocabulary.codesIn reads on the host side: a count, then finding<i>Code from
/// 0. An empty list is a real answer - a refusal that names no code still says the plan cannot be printed.
List<String> _planRefusalCodes(Object? params) {
  if (params is! Map) return const <String>[];
  final count = int.tryParse('${params['findingCount'] ?? ''}') ?? 0;
  final codes = <String>[];
  for (var i = 0; i < count; i++) {
    final code = '${params['finding${i}Code'] ?? ''}'.trim();
    if (code.isNotEmpty) codes.add(code);
  }
  return codes;
}

/// The refusal code in a response map or a thrown error, or '' when there is none.
///
/// A code can arrive three ways: as the PlatformException's own code, as `error`/`errorCode`/`code` in a
/// response map, or inside the host's message when the host chose not to publish it. The last one is why
/// CODES_IN_MESSAGES-style scanning exists on this side: a code the host withholds still has to be
/// worded, and a refusal the app cannot word is the same to the person as no refusal at all.
String _failureCode(Object? errorOrResult) {
  String raw = '';
  if (errorOrResult is PlatformException) {
    raw = errorOrResult.code;
    final message = errorOrResult.message ?? '';
    if (message.isNotEmpty) raw = '$raw $message';
  } else if (errorOrResult is Map) {
    raw = '${errorOrResult['errorCode'] ?? errorOrResult['code'] ?? errorOrResult['error'] ?? ''} '
        '${errorOrResult['message'] ?? ''}';
  } else {
    raw = '$errorOrResult';
  }
  for (final known in _knownCodes) {
    if (raw.contains(known)) return known;
  }
  return raw.trim();
}

/// Codes whose sentence this file owns outright. The host sends its own sentence with these, in the host's
/// own language (Arabic), and notSentText would otherwise prefer that sentence over the one in this file -
/// which is how an English reader was shown an Arabic paragraph about a refusal. The host message stays in
/// the log; it is not put on screen for these codes.
const Set<String> _hostMessageNeverShown = {
  'NO_PROTOCOL_KNOWN',
  'PAPER_PREFLIGHT',
  'SECURE_PRINT',
  'PAYLOAD_EMPTY',
  'PAYLOAD_TOO_LARGE',
  'ROTATION',
  'DOCUMENT_PAGES_MISSING',
  'DOCUMENT_UNREADABLE_BEFORE_SEND',
};

/// Every code this file can word. Longest first, so DOCUMENT_PAGES_MISSING is not shadowed by a prefix.
const List<String> _knownCodes = [
  // 51.70: the four Office refusals. Without them a thrown PlatformException's code arrives as the
  // whole "CODE message" string, no set membership matches it, and the family fallback never fires -
  // the refusal then fell to the last branch and was worded as a job that may have printed.
  'POLICY_REFUSES_TEXT_ONLY',
  'TEXT_ROUTE_NOT_APPROVED',
  'NO_EXTRACTOR_FOR',
  'NO_TEXT_IN',
  'PRINT_SETTINGS_INCOMPATIBLE',
  'DOCUMENT_UNREADABLE_BEFORE_SEND',
  'DOCUMENT_PAGES_MISSING',
  'NO_DOCUMENT_TO_SEND',
  'DOCUMENT_NOT_CHECKED',
  'INVALID_REQUEST_TRACE_ID',
  'PRINT_DECISION_CHANGED',
  'JOB_SETTINGS_REFUSED',
  'PRINTER_UNIDENTIFIED',
  'PRINTER_NOT_FOUND',
  'NO_SOURCE_SELECTED',
  'CAPABILITIES_UNKNOWN',
  'NO_PROTOCOL_KNOWN',
  'PAPER_PREFLIGHT',
  'PAYLOAD_TOO_LARGE',
  'PAYLOAD_EMPTY',
  'SECURE_PRINT',
  'ROTATION',
  'OUTCOME_UNCERTAIN',
  'PLAINTEXT_DOCUMENT_BLOCKED',
  'NETWORK_NOT_CONFIRMED',
  'PRINTER_SENDS_FROZEN',
];

String _hostMessageOf(Object? errorOrResult) {
  if (errorOrResult is PlatformException) return errorOrResult.message ?? '';
  if (errorOrResult is Map) return '${errorOrResult['message'] ?? ''}';
  return '';
}

/// The failure's own code, before any scanning of the message: the exception's code, or the map's error
/// field. [_failureCode] searches the text for any code it knows, which is right for a host that withholds
/// the code - and wrong for telling a refusal apart from a message that merely mentions one.
String _ownCodeOf(Object? errorOrResult) {
  if (errorOrResult is PlatformException) return errorOrResult.code.trim();
  if (errorOrResult is Map) {
    return '${errorOrResult['errorCode'] ?? errorOrResult['code'] ?? errorOrResult['error'] ?? ''}'.trim();
  }
  return '';
}

/// What the printer's refusal carried: its RFC 8011 keyword, and whether that family proves nothing printed.
class PrinterRejectedFacts {
  const PrinterRejectedFacts({required this.keyword, required this.rejectedBeforePrint});
  final String keyword;
  final bool rejectedBeforePrint;
}

/// The refusal facts in a thrown exception or a result map, or null when the host sent none.
///
/// Null is not empty: a host that predates this carries no keyword, and the sentence then says the printer
/// refused the job without inventing a reason for it.
PrinterRejectedFacts? printerRejectedFactsOf(Object? errorOrResult) {
  Object? details;
  if (errorOrResult is PlatformException) details = errorOrResult.details;
  if (errorOrResult is Map) details = errorOrResult;
  if (details is! Map) return null;
  final keyword = '${details['ippKeyword'] ?? ''}'.trim();
  if (keyword.isEmpty) return null;
  final flag = details['rejectedBeforePrint'];
  return PrinterRejectedFacts(
    keyword: keyword,
    // A host that sent a keyword but no flag still gets the family's own answer, which is the rule this
    // file applies everywhere: read what the value means rather than trusting a second field to repeat it.
    rejectedBeforePrint: flag is bool ? flag : keyword.startsWith('client-error-'),
  );
}

/// What the confirm screen says when a multi-document run stopped at a document the printer refused.
///
/// Row 51.123's sibling for the job path: the run stops at the first document that does not print, and until
/// this the screen said which document stopped and how many printed while the reason - "FAILED: <failure text>"
/// - stayed in the log. The reason is worded here instead, from the printer's keyword, and the two facts the raw
/// string carried are kept: which document stopped, and how many printed before it.
///
/// This is the one place a job can stop part-way, so it never claims nothing was sent: the documents before the
/// stopped one may already be on paper, and the caller keeps the printer acknowledgement for that reason.
String jobStoppedRejectedText(
  String lang, {
  required String fileName,
  required String keyword,
  required int printed,
  required int total,
}) {
  final ar = lang != 'en';
  final name = fileName.trim();
  final where = name.isEmpty ? (ar ? 'أحد المستندات' : 'one of the documents') : name;
  final reason = printerRejectedReasonText(lang, keyword);
  final why = reason.isEmpty
      ? (ar ? 'رفضت الطابعة إرساله.' : 'The printer refused it.')
      : (ar ? 'رفضت الطابعة إرساله: $reason.' : 'The printer refused it: $reason.');
  final counts = ar ? 'طُبعت $printed من $total.' : '$printed of $total printed.';
  final rest = ar
      ? 'والمستندات التي بعده لم تُرسل.'
      : 'The documents after it were not sent.';
  return ar
      ? 'توقّفت المهمة عند $where. $why $counts $rest'
      : 'The job stopped at $where. $why $counts $rest';
}

/// The printer's own keyword, worded for the screen's language. Empty when there is no keyword.
///
/// A keyword this table does not know is shown as itself: it is a value the person can compare with the
/// printer's panel, and the alternative - a sentence that says "an error" - is less than the printer said.
String printerRejectedReasonText(String lang, String keyword) {
  final k = keyword.trim();
  if (k.isEmpty) return '';
  final ar = lang != 'en';
  const Map<String, Map<String, String>> words = {
    'client-error-document-format-not-supported': {
      'en': 'the printer does not take this file format',
      'ar': 'الطابعة لا تقبل صيغة هذا الملف',
    },
    'client-error-document-format-error': {
      'en': 'the printer could not read this file',
      'ar': 'الطابعة لم تستطع قراءة هذا الملف',
    },
    'client-error-attributes-or-values-not-supported': {
      'en': 'the printer does not support the settings this job asked for',
      'ar': 'الطابعة لا تدعم الإعدادات التي طلبتها هذه المهمة',
    },
    'client-error-attribute-values-not-supported': {
      'en': 'the printer does not support the settings this job asked for',
      'ar': 'الطابعة لا تدعم الإعدادات التي طلبتها هذه المهمة',
    },
    'client-error-conflicting-attributes': {
      'en': 'two of the settings this job asked for cannot be used together',
      'ar': 'إعدادان في هذه المهمة لا يمكن استخدامهما معًا',
    },
    'client-error-not-possible': {
      'en': 'the printer cannot do this job as asked',
      'ar': 'الطابعة لا تستطيع تنفيذ هذه المهمة كما طُلبت',
    },
    'client-error-compression-not-supported': {
      'en': 'the printer does not take the compression this job used',
      'ar': 'الطابعة لا تقبل الضغط الذي استخدمته هذه المهمة',
    },
    'server-error-busy': {
      'en': 'the printer is busy with another job',
      'ar': 'الطابعة مشغولة بمهمة أخرى',
    },
    'server-error-not-accepting-jobs': {
      'en': 'the printer is not accepting jobs',
      'ar': 'الطابعة لا تقبل مهامًا الآن',
    },
    'server-error-service-unavailable': {
      'en': 'the printer print service is unavailable',
      'ar': 'خدمة الطباعة في الطابعة غير متاحة',
    },
    'server-error-device-error': {
      'en': 'the printer reported a device error',
      'ar': 'الطابعة تُبلغ عن خطأ في الجهاز',
    },
    'server-error-internal-error': {
      'en': 'the printer reported an internal error',
      'ar': 'الطابعة تُبلغ عن خطأ داخلي',
    },
    'server-error-temporary-error': {
      'en': 'the printer reported a temporary error',
      'ar': 'الطابعة تُبلغ عن خطأ مؤقت',
    },
  };
  final entry = words[k];
  if (entry == null) return k;
  return entry[ar ? 'ar' : 'en']!;
}

/// The Office note key the host sent with this failure, or ''. Both shapes carry it: details on the
/// exception, and the same two names in a response map.
String _officeKeyOf(Object? errorOrResult) {
  Object? details;
  if (errorOrResult is PlatformException) details = errorOrResult.details;
  if (errorOrResult is Map) details = errorOrResult;
  if (details is Map) {
    final direct = '${details['noteKey'] ?? ''}'.trim();
    if (direct.isNotEmpty) return direct;
    // 51.70: the same pair nested one level down. A details map assembled for the exception shape
    // carries it under params when a host adds keys beside it, and the key must not be lost to the
    // nesting - that is how the refusal fell back to the host's Arabic sentence on an English screen.
    final nested = details['params'];
    if (nested is Map) {
      final key = '${nested['noteKey'] ?? ''}'.trim();
      if (key.isNotEmpty) return key;
    }
  }
  // 51.70: a host that named the key in the code or the message rather than in details. The key is a
  // stable name, so finding it is enough to word the sentence; the rest of that message is never shown.
  final text = errorOrResult is PlatformException
      ? '${errorOrResult.code} ${errorOrResult.message ?? ''}'
      : '$errorOrResult';
  return RegExp(r'OFFICE_NOTE_[A-Z_]+').firstMatch(text)?.group(0) ?? '';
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
