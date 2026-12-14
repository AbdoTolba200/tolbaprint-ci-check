import 'dart:async';

import 'seed_draft.dart';
import '../widgets/printer_location_widgets.dart';
import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../widgets/waste_check_section.dart';
import '../bridge/tolba_bridge.dart';
import 'document_finding_strings.dart';
import 'plan_line_strings.dart';
import '../models/app_models.dart';
import '../models/release_words.dart';
import '../models/printer_print_gate.dart';
import '../models/margin_policy.dart';
import '../models/engine_flags.dart';
import '../models/office_note_text.dart';
import '../widgets/bidi_text.dart' show bidiDirectionOf, isolateBidiRuns;
import '../models/interrupted_send.dart';
import '../models/print_decision.dart';
import '../models/print_plan_record.dart' show sheetsFor;
import '../models/tls_pin_status.dart';
import 'quick_print_door_words.dart';
import '../models/undo_hold.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/a11y_labels.dart';
import '../widgets/colour_notice_banner.dart';
import '../widgets/banner.dart';
import '../widgets/printer_state_alert.dart';
import '../widgets/interrupted_send_dialog.dart';
import '../widgets/interrupted_send_strings.dart';
import '../widgets/loading_pane.dart';
import '../widgets/info_tile.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/print_decision_panel.dart';
import '../widgets/printer_ack_dialog.dart';
import '../widgets/section_card.dart';
import '../widgets/secure_print_card.dart';
import '../widgets/secure_print_strings.dart';
import '../widgets/section_header.dart';
import '../widgets/tls_pin_card.dart';
import '../widgets/tls_pin_strings.dart';
import '../widgets/undo_hold_card.dart';
import '../widgets/undo_hold_strings.dart';
import '../widgets/print_refusal.dart';
import 'print_flow_shared.dart';
import 'print_readiness.dart';
import '../widgets/field_label.dart';

/// The confirm screen's own sheet estimate for one document: copies × the pages
/// actually going to print, two pages a sheet when the job is two-sided. Null
/// when the core never reported a usable page count.
///
/// [sheetsFor] is the same function the waste card and the saved-plan line use.
/// Before this the screen multiplied copies by pages and ignored duplex, so on a
/// two-sided job it said 47 sheets where the job needs 24.
int? confirmSheetsEstimate({
  required int pages,
  required int copies,
  required bool duplex,
}) =>
    pages <= 0 ? null : sheetsFor(pages: pages, copies: copies, duplex: duplex);

/// Step 4 of the print journey: review and submit.
///
/// Honest-by-construction:
///  - the printer shown (and submitted to) is the EXPLICITLY selected one —
///    with no selection the screen prompts for a choice instead of silently
///    printing to `printers.first`;
///  - the sheet count is a labeled estimate computed as copies × selected
///    pages, and says "unknown" when the core never reported a page count;
///  - submit failures surface the real error inline and keep the button
///    retry-safe.
/// Spec 50.9: the job is held locally for ten seconds unless the user changes it.
const int kDefaultUndoHoldSeconds = 10;

/// Row 52.28: the band the confirm step's copy count moves in. The setup
/// step allows 1..999 because a saved preset may carry a big run; this
/// control is the "three copies at the printer" case and stops at 99.
const int kConfirmCopiesMin = 1;
const int kConfirmCopiesMax = 99;

/// Lets a card that sits above this screen press Print for it (spec 50.3).
/// The press runs the screen's own submit, so every check on this screen
/// (capabilities, the printer acknowledgement, the hold window, the PIN) still
/// applies. [canSubmit] is the screen's own answer, [error] the failure it
/// would show, and [busy] is true while a submit is in flight.
class PrintConfirmController {
  final ValueNotifier<bool> canSubmit = ValueNotifier<bool>(false);
  final ValueNotifier<String?> error = ValueNotifier<String?>(null);
  final ValueNotifier<bool> busy = ValueNotifier<bool>(false);
  Future<void> Function()? _run;

  /// Does nothing until the screen is built and able to submit.
  Future<void> submit() async => _run?.call();
}

class PrintConfirmScreen extends StatefulWidget {
  const PrintConfirmScreen({
    super.key,
    required this.bridge,
    required this.setSection,
    this.controller,
    this.embedded = false,
  });

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;
  final PrintConfirmController? controller;

  /// True under a card that owns Edit, Print and the failure line: this screen
  /// then leaves out its own buttons so there is one Print, not two.
  final bool embedded;

  @override
  State<PrintConfirmScreen> createState() => _PrintConfirmScreenState();
}

class _PrintConfirmScreenState extends State<PrintConfirmScreen> {
  // Memoized setup future — one channel call per document/printer state;
  // rebuilds (e.g. the submitting flag) never re-query the core.
  Future<PrintSetupVm>? _setupFuture;
  Future<Map<String, dynamic>>? _costFuture;
  // 38.4: the busy notice for the selected printer, keyed on what changes it.
  Future<Map<String, dynamic>>? _busyFuture;
  String? _busyKey;
  // The copy count _costFuture was computed for. A changed count is a
  // different estimate, and reusing the old one would price a job that is
  // not the one about to be sent.
  int? _costCopies;
  String _setupSignature = '';

  Future<Map<String, dynamic>?>? _documentReviewFuture;
  String _documentReviewSignature = '';

  Future<Map<String, dynamic>?> _documentReview() {
    final signature = '${_signature()}|${widget.bridge.printDraft}';
    if (_documentReviewFuture == null || signature != _documentReviewSignature) {
      _documentReviewSignature = signature;
      _documentReviewFuture = widget.bridge.documentPlanReview();
    }
    return _documentReviewFuture!;
  }

  bool _submitting = false;
  String? _submitError;

  /// Rows 44.1/44.2: the thermal file route. A printer the engine calls thermal or label prints the
  /// source file as raw ZPL or EPL; there is no page model to plan, so the plan submit is not the
  /// door for it. True only when both halves exist: a thermal-category printer and a source id.
  bool get _thermalFileRoute {
    final printer = widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');
    final category = (printer?.printerCategory ?? '').trim().toLowerCase();
    return (category == 'thermal' || category == 'label') &&
        widget.bridge.preview.sourceId.isNotEmpty;
  }

  /// Why the thermal send stopped, in the person's language. Empty when nothing has gone wrong.
  String _thermalRefusal = '';

  /// Sends the source file to a thermal printer. The host reads the file's own bytes and refuses a
  /// file that is not raw ZPL or EPL by name - this screen never converts one into text and never
  /// claims a send the printer did not take.
  Future<void> _printThermalFile() async {
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    final sourceId = widget.bridge.preview.sourceId;
    if (printerId.isEmpty || sourceId.isEmpty || _submitting) return;
    setState(() {
      _submitting = true;
      _thermalRefusal = '';
    });
    Map<String, dynamic> answer = const <String, dynamic>{};
    try {
      answer = await widget.bridge.printThermalFile(printerId: printerId, sourceId: sourceId);
    } catch (_) {
      answer = const <String, dynamic>{'ok': false, 'error': 'SEND_FAILED'};
    }
    if (!mounted) return;
    final lang = AppLocalizations.of(context).localeName;
    setState(() {
      _submitting = false;
      if (answer['ok'] == true) return;
      final code = answer['error']?.toString() ?? '';
      _thermalRefusal = switch (code) {
        'NOT_ZPL_OR_EPL' => pfs(lang, 'thermalNotRawLabel'),
        'FILE_TOO_LARGE' => pfs(lang, 'thermalFileTooLarge'),
        _ => pfs(lang, 'thermalSendFailed'),
      };
    });
  }

  // The Print-Job gate refused because the printer's certificate is not trusted
  // yet. Its own state: nothing was sent, no job exists, and the fingerprint
  // sits under the refusal. Never folded into the generic submit failure, which
  // says the job may have printed.
  PrintTrustStep _certTrust = PrintTrustStep.notRequired;
  TlsPinStatusVm? _certStatus;

  // The plan the user is looking at (null: panel hidden or host cannot answer).
  PrintDecisionVm? _shownDecision;
  bool _checkingDecision = false;

  // Undo window (62a, spec 50.9). Ten seconds by default; the user can pick 0
  // (the engine then dispatches at once) or 5. The window only exists while
  // the app still controls the job.
  int _holdSeconds = kDefaultUndoHoldSeconds;

  // A held submit: the engine accepted the job and is holding it. The screen
  // keeps what the interrupted-send choice needs.
  //
  // [_holdId] is the ACTIVE hold: while it is set the app still controls the
  // job, so Print stays disabled and no second job is stacked behind it.
  // [_cardHoldId] is what the undo card is showing; it outlives the active hold
  // so the final state (cancelled, sent, failed) stays readable on screen.
  String? _holdId;
  String? _cardHoldId;

  /// What the card on screen last reported. A job the engine says it SENT is with the printer, and a
  /// Print button under that card is an invitation to send the same document a second time: gate run
  /// 48313801172's printing and confirmed captures both still offered "Start printing". The journal's
  /// own dedupe only covers a few seconds, so the screen is what has to keep the button away.
  UndoHoldKind? _cardKind;
  PrintSetupVm? _holdSetup;
  String _holdPrinterId = '';
  // Set when the engine reported a job that may have printed (DISPATCH_FAILED or
  // OUTCOME_UNCERTAIN). The next Print asks the user to confirm they checked the
  // printer first: a one-tap resend is exactly what duplicates a page.
  bool _needsPrinterAck = false;

  /// The printer and document the acknowledgement belongs to: see _ackIdentity.
  String _ackKey = '';

  // 38.21: the office text route the engine reports for the file on screen, and
  // the user's answer to it. TEXT means the send prints the extracted text and
  // not the file, so the screen asks before Print. The answer is kept only for
  // the document it was given for ([_officeTextKey]), so a yes given for one file
  // can never approve another.
  bool _officeTextRoute = false;

  /// Row 50.85: the Office route note in the language the app is speaking, or the host's own words
  /// when the host named a route this app cannot word (Route.Refused, or a TEXT route whose approval
  /// answer it did not send). The host's note is never replaced by an invented sentence.
  String _officeNoteLine(AppLocalizations l10n) {
    // One call: key first, then the route the host named, then the host's own sentence (OfficeNoteText.resolve).
    return OfficeNoteText.resolve(
      l10n.localeName,
      key: widget.bridge.officeNoteKey,
      params: widget.bridge.officeNoteParams,
      route: widget.bridge.officeRoute,
      needsUserApproval: widget.bridge.officeNeedsApproval,
      hostNote: widget.bridge.officeNote,
    );
  }
  // Whether this text route still needs the user's yes, from the host. A TEXT route
  // the host's policy already approves (needsUserApproval false) prints without a
  // question; where the host does not say, the screen asks.
  bool _officeTextAsks = false;
  bool? _officeTextAnswer;
  String _officeTextKey = '';

  // The multi-document job (spec 8.48-8.52): whether the core has been asked what the job holds,
  // whether this screen has told it the job's own options, and the last option set it sent, so a
  // rebuild does not send the same numbers again.
  bool _jobLoaded = false;
  bool _jobOptionsSynced = false;
  String _jobOptionsKey = '';

  // The engine's recorded decision for the print on screen: the id, and which
  // print it belongs to. Kept only while that print is unchanged, so a job for
  // another printer, document, page range or copy count never carries the
  // decision the user made about a different one.
  String? _decisionId;
  String _decisionIdKey = '';

  // Secure print: the PIN exists only in this controller until submit.
  final TextEditingController _pinController = TextEditingController();
  EngineFlags _flags = const EngineFlags();

  @override
  void initState() {
    super.initState();
    widget.controller?._run = _runFromController;
    widget.bridge.getEngineFlags().then((f) {
      if (!mounted) return;
      setState(() => _flags = f);
      // The dialog below is what replaces the engine's legacy second-press.
      if (f.interruptedSendChoice) widget.bridge.setInterruptedSendDialogAvailable(true);
    });
    // Holds the app lost are taken once at app level (app_shell). This only
    // makes sure the take happened if the shell has not built yet; it is a
    // no-op after the first call, so opening this screen twice cannot re-take
    // them or bring back a dismissed notice.
    widget.bridge.ensureDroppedUndoHoldsLoaded();
    // Seeded, not left empty: the first build must not look like a change of
    // printer or document, or it would wipe an acknowledgement that was just set.
    _ackKey = _ackIdentity() ?? '';
    _pinController.addListener(_onSecurePinChanged);
    _refreshReleaseDescription();
    _loadJob();
    // Row 50.89: the host's sentence for this file belongs to the step that sends it. The source step
    // asks for it when the FILE changes and the bridge asks again when the PRINTER changes; neither
    // runs for someone who is already here, and neither promises that the sentence on screen belongs
    // to the file and printer this step is about to send. Asking here is what makes the warning
    // impossible to lose by walking to this screen. Fire-and-forget: the bridge notifies when the
    // answer lands, and the screen renders without a note until it does.
    unawaited(_refreshOfficeNote());
  }

  /// Row 50.89: asks the host for the Office route note of the file this step will send, on the
  /// selected printer. Empty file or no printer answers nothing, and nothing is invented here.
  Future<void> _refreshOfficeNote() async {
    final fileName = widget.bridge.preview.fileName.trim();
    if (fileName.isEmpty) return;
    await widget.bridge.refreshOfficeNote(fileName);
  }

  void _onSecurePinChanged() {
    final hasPin = _pinController.text.isNotEmpty;
    if (hasPin == _lastPinState) return;
    _lastPinState = hasPin;
    _refreshReleaseDescription();
  }

  /// Row 43.1: asks the host what the printer declares about this secure job. The host reads the
  /// printer's own Get-Printer-Attributes reply, so the sentence below is the printer's statement
  /// and not the screen's guess about it.
  Future<void> _refreshReleaseDescription() async {
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    if (printerId.isEmpty) {
      if (mounted && _release != null) setState(() => _release = null);
      return;
    }
    final vm = await widget.bridge.describeRelease(
      printerId: printerId,
      holdForRelease: _pinController.text.isNotEmpty,
      accountingRequired: false,
    );
    if (!mounted) return;
    setState(() => _release = vm);
  }

  @override
  void dispose() {
    widget.controller?._run = null;
    // The engine's "the UI can show the interrupted-send dialog" announcement is
    // per screen: leaving the screen hands the decision back to the engine's
    // legacy path instead of leaving the flag set app-wide.
    if (_flags.interruptedSendChoice) widget.bridge.setInterruptedSendDialogAvailable(false);
    _pinController.removeListener(_onSecurePinChanged);
    _pinController.clear();
    _pinController.dispose();
    super.dispose();
  }

  /// What one print is, for the decision trail: printer, document, pages and
  /// copies. A change in any of them is a different print, and a different print
  /// must not inherit the previous decision id.
  String _printIdentity(String printerId, PrintSetupVm setup,
      Map<String, dynamic> draft, String? rangeOverride) {
    final range = rangeOverride ?? _draftValue(draft, 'pageRange', setup.pageRange);
    final copies = _copiesFor(setup, draft);
    return '$printerId|${setup.fileName}|${setup.pageCount}|$range|$copies';
  }

  /// The decision id for this print, written once per print. Null when the host
  /// cannot write one: the submit then goes without an id instead of not going.
  Future<String?> _decisionIdFor(String printerId, PrintSetupVm setup,
      Map<String, dynamic> draft, String? rangeOverride) async {
    final identity = _printIdentity(printerId, setup, draft, rangeOverride);
    if (identity == _decisionIdKey) return _decisionId;
    // A different print: drop the old id before asking for a new one, so a slow
    // answer can never leave the previous print's id on this one.
    _decisionIdKey = identity;
    _decisionId = null;
    final duplex = _draftValue(draft, 'duplexMode', 'SIMPLEX').toUpperCase();
    final id = await widget.bridge.recordPrintDecision(
      // 50.25: two different numbers, not the same one twice. `pages` is the document's own page
      // count - what the setup screen shows and what the identity above is built on - and
      // `selectedPages` is how many of them the user kept. This used to pass the kept selection for
      // both, so a real submit recorded pages == selectedPages, the exclusion computed to 0 every
      // time, and the plan section's "left out" line could only ever appear from a hand-built
      // record. What the job prints is decided on the send path and does not read this.
      pages: setup.pageCount > 0 ? setup.pageCount : null,
      selectedPages: widget.bridge.preview.pageSelectionSupported ? widget.bridge.preview.selectedPages.length : null,
      copies: _copiesFor(setup, draft),
      // Colour content of the document is not known here, so it is not claimed.
      wantsDuplex: duplex.contains('DUPLEX') || duplex.contains('TWO'),
      mediaSize: _payloadValue(draft, 'paperSize'),
      mediaType: _draftValue(draft, 'mediaType', 'Auto'),
      quality: _payloadValue(draft, 'quality'),
      // The engine reads printerIds, not a single id: the record is about the
      // printer this job actually goes to.
      printerIds: [printerId],
    );
    // The print changed while the engine was writing: that id belongs to the
    // print it was written for, not to this one.
    if (identity != _decisionIdKey) return null;
    _decisionId = id;
    return id;
  }

  String _signature() {
    final preview = widget.bridge.preview;
    final printerId = widget.bridge.selectedPrinterId ?? '';
    return '$printerId|${preview.fileName}|${preview.mimeType}|${preview.totalPages}|${preview.pageRange}';
  }

  /// What the printer acknowledgement belongs to: the printer and the document,
  /// nothing else. The model carries no document id, so the preview's file name,
  /// mime type and page count stand in for it. Deliberately not the page range
  /// and not the printer list: changing the selection is the same document, and
  /// a list refresh is the same printer, so neither may wipe an acknowledgement
  /// about whether an earlier job printed.
  ///
  /// Null when the identity is not complete yet (no printer, no file, no page
  /// count): half a state is not a different job, and treating it as one would
  /// wipe the acknowledgement while the screen is still loading.
  String? _ackIdentity() {
    final preview = widget.bridge.preview;
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    final fileName = preview.fileName.trim();
    if (printerId.isEmpty || fileName.isEmpty || preview.totalPages <= 0) return null;
    return '$printerId|$fileName|${preview.mimeType}|${preview.totalPages}';
  }

  Future<PrintSetupVm> _ensureSetupFuture() {
    final signature = _signature();
    if (_setupFuture == null || signature != _setupSignature) {
      _setupSignature = signature;
      _setupFuture = widget.bridge.currentPrintSetup();
      _costFuture = null;
      _costCopies = null;
      _busyFuture = null;
      _busyKey = null;
    }
    return _setupFuture!;
  }

  /// 38.4: the busy notice is about the printer this job would go to, so it is asked for the selected printer
  /// with the values the job would use. The host answers either an alternative or the reason there is none.
  Future<Map<String, dynamic>> _ensureBusyFuture(PrintSetupVm setup, int copies) {
    final printerId = (widget.bridge.selectedPrinterId ?? '').trim();
    final pages = setup.supportsPageSelection && setup.selectedPages.isNotEmpty
        ? setup.selectedPages.length
        : setup.pageCount;
    final draft = widget.bridge.printDraft;
    final color = _draftValue(draft, 'colorMode', 'AUTO').toUpperCase();
    final key = '$printerId|$copies|$pages|$color';
    if (_busyFuture == null || _busyKey != key) {
      _busyKey = key;
      _busyFuture = widget.bridge.getBusyNotice(
        printerId: printerId,
        pages: pages > 0 ? pages : null,
        copies: copies,
        colorContent: color.contains('COLOR') ? true : null,
        wantsDuplex:
            _draftValue(draft, 'duplexMode', 'SIMPLEX').toUpperCase().contains('DUPLEX'),
        mediaSize: _payloadValue(draft, 'paperSize'),
        mediaType: _payloadValue(draft, 'mediaType'),
      );
    }
    return _busyFuture!;
  }

  Future<Map<String, dynamic>> _ensureCostFuture(PrintSetupVm setup, int copies) {
    if (_costFuture == null || _costCopies != copies) {
      _costCopies = copies;
      _costFuture = null;
      final pages = setup.supportsPageSelection && setup.selectedPages.isNotEmpty
          ? setup.selectedPages.length
          : setup.pageCount;
      if (pages <= 0) {
        _costFuture = Future.value(const {
          'available': false,
          'reason': 'PAGE_COUNT_UNKNOWN',
        });
        return _costFuture!;
      }
      final color = _draftValue(widget.bridge.printDraft, 'colorMode', 'AUTO').toUpperCase();
      _costFuture = widget.bridge.estimatePrintCost(
        pages: pages,
        copies: copies,
        colorPages: color.contains('COLOR') ? pages : 0,
        // 18.1: the paper type this job will print on. Only what the printer reported: an unreported
        // type stays null so the estimate uses the generic price rather than a guessed type.
        paperType: _payloadValue(widget.bridge.printDraft, 'mediaType'),
        // 18.1: the user's per-type prices travel only when they entered some. The host decides whether the
        // estimate is on at all, so the screen never shows a cost the switch turned off.
        paperCostByType: widget.bridge.settings.paperCostByType.isEmpty
            ? null
            : widget.bridge.settings.paperCostByType,
        paperCostPerSheet: widget.bridge.settings.paperCostPerSheet > 0
            ? widget.bridge.settings.paperCostPerSheet
            : null,
        pageCost: widget.bridge.settings.pageCost > 0 ? widget.bridge.settings.pageCost : null,
        colorSurchargePerPage: widget.bridge.settings.colorSurchargePerPage > 0
            ? widget.bridge.settings.colorSurchargePerPage
            : null,
        tonerCostPerPercent: widget.bridge.settings.tonerCostPerPercent > 0
            ? widget.bridge.settings.tonerCostPerPercent
            : null,
        currency: widget.bridge.settings.costCurrency,
      );
    }
    return _costFuture!;
  }

  String _draftValue(Map<String, dynamic> draft, String key, String fallback) {
    final value = draft[key]?.toString();
    if (value == null || value.isEmpty) return fallback;
    return value;
  }

  /// The value this job will actually use for [key], or null when nothing was
  /// reported. Absence is never replaced with a default: the tile renders
  /// "not reported" and the submit omits the field.
  String? _reportedValue(Map<String, dynamic> draft, String key) {
    final value = draft[key]?.toString().trim();
    if (value == null || value.isEmpty) return null;
    return value;
  }

  /// What goes on the wire for [key], or null when the field must be omitted.
  /// The host's "let the printer decide" id means exactly that: we send
  /// nothing, because the host would otherwise map it back to a real size.
  String? _payloadValue(Map<String, dynamic> draft, String key) {
    final value = _reportedValue(draft, key);
    if (value == null || value.toUpperCase() == 'UNKNOWN') return null;
    return value;
  }

  /// [key]'s value in the printer's own label, or the honest wording for a
  /// value the printer never reported.
  String _reportedLabel(
    List<OptionItemVm> options,
    Map<String, dynamic> draft,
    String key,
  ) {
    final value = _reportedValue(draft, key);
    if (value == null) {
      return pfs(AppLocalizations.of(context).localeName, 'setupValueNotReported');
    }
    final label = PrintReadiness.optionLabel(options, value);
    if (label == value && value.toUpperCase() == 'UNKNOWN') {
      // The host's printer-default id, with no entry to carry its label.
      return pfs(AppLocalizations.of(context).localeName, 'setupPrinterDefault');
    }
    return label;
  }

  /// The source this job requests, as the person reads it, or empty when it requests none.
  ///
  /// The automatic choice is not a source: it is the absence of a request, and the payload then
  /// carries no media-source attribute at all. Handing "AUTO" to the panel as if it were a tray would
  /// put a name on screen for something the job never asks the printer for.
  String _requestedTrayLabel(PrintSetupVm setup, Map<String, dynamic> draft) {
    final id = _draftValue(draft, 'paperSource', 'AUTO').trim();
    if (id.isEmpty || id.toUpperCase() == 'AUTO') return '';
    return PrintReadiness.optionLabel(setup.inputTrays, id);
  }

  /// [key]'s value, or the honest wording when nothing was reported.
  String _reportedText(Map<String, dynamic> draft, String key) {
    final value = _reportedValue(draft, key);
    if (value == null) {
      return pfs(AppLocalizations.of(context).localeName, 'setupValueNotReported');
    }
    if (value.toUpperCase() == 'UNKNOWN') {
      return pfs(AppLocalizations.of(context).localeName, 'setupPrinterDefault');
    }
    return value;
  }

  /// 6.20: the draft carries the engine's own scaling keyword ("fit", "actual"), because that is
  /// what the job sends. An empty draft means nobody chose: the host no longer writes a default,
  /// the transport omits the attribute, and the printer decides - so the line says that instead of
  /// printing nothing or claiming the printer never reported scaling.
  String _scalingText(Map<String, dynamic> draft) {
    final value = _reportedValue(draft, 'scalingMode');
    if (value == null) {
      return pfs(AppLocalizations.of(context).localeName, 'setupPrinterDefault');
    }
    final ar = AppLocalizations.of(context).localeName == 'ar';
    switch (value.trim().toLowerCase()) {
      case 'fit':
        return ar ? 'ملاءمة (الصفحة كاملة)' : 'Fit (whole page)';
      case 'actual':
        return ar ? 'الحجم الفعلي' : 'Actual size';
      case 'fill':
        return ar ? 'تعبئة الصفحة' : 'Fill page';
      default:
        return _reportedText(draft, 'scalingMode');
    }
  }

  int _draftInt(Map<String, dynamic> draft, String key, int fallback) {
    final value = draft[key];
    if (value is int) return value;
    if (value is num) return value.toInt();
    return fallback;
  }

  /// Row 52.28: whether this printer reported copies as something it can do.
  ///
  /// The host sends one of `available`, `limited`, `unknown`, `unsupported`
  /// (OptionAvailability, lowercased on the bridge). Only the first two are
  /// selectable - the same rule the setup step uses, and the same rule the
  /// engine applies in enforceCanonicalPayload, which rewrites copies to 1 on
  /// every other path before it builds the payload. `unknown` is deliberately
  /// not a yes: nothing reported is not support, and a count set on it would be
  /// normalised away rather than printed.
  ///
  /// Where this can disagree: the host computes `support` for the printer's
  /// resolved default protocol, while the engine re-resolves it for the protocol
  /// actually submitted. A user who changed protocol on the setup step can make
  /// the two differ, and this screen can only speak for the support it was
  /// given; the engine's own normalisation still decides what is printed.
  bool _copiesSelectable(PrintSetupVm setup) {
    final state = (setup.support['copies'] ?? '').trim().toLowerCase();
    return state == 'available' || state == 'limited';
  }

  /// The copy count this print will really use: the only number this screen
  /// shows, estimates with, records or submits.
  ///
  /// A printer that did not report copies gets 1, because that is what the
  /// engine will send. The draft may still hold a count a preset wrote; showing
  /// it while one copy prints is the lie this row removes.
  int _copiesFor(PrintSetupVm setup, Map<String, dynamic> draft) {
    if (!_copiesSelectable(setup)) return kConfirmCopiesMin;
    return _draftInt(draft, 'copies', kConfirmCopiesMin)
        .clamp(kConfirmCopiesMin, kConfirmCopiesMax);
  }

  /// Read-only plan for this job. Missing inputs stay missing: colour content
  /// of the document is not known here, so it is not claimed.
  Future<PrintDecisionVm?> _loadDecision(PrintSetupVm setup, Map<String, dynamic> draft) {
    final duplex = _draftValue(draft, 'duplexMode', 'SIMPLEX').toUpperCase();
    return widget.bridge.explainPrintDecision(
      pages: _draftValue(draft, 'pageRange', setup.pageRange),
      copies: _copiesFor(setup, draft),
      wantsDuplex: duplex.contains('DUPLEX') || duplex.contains('TWO'),
      mediaSize: _payloadValue(draft, 'paperSize'),
      mediaType: _draftValue(draft, 'mediaType', 'Auto'),
      quality: _payloadValue(draft, 'quality'),
      // 34.11: the finishing the sheet holds, through the same expression the two submit paths use,
      // so the plan shown, the plan re-checked and the payload sent cannot disagree about it.
      finishing: _draftValue(draft, 'finishing', ''),
    );
  }

  /// Re-checks the plan the user is looking at, right before sending.
  /// Read-only: it never switches printer or tray. Returns false when the send
  /// must stop, either because the user went back or because the check itself
  /// could not run to completion.
  Future<bool> _decisionStillValid(
    String printerId,
    PrintSetupVm setup,
    Map<String, dynamic> draft,
  ) async {
    final shown = _shownDecision;
    // Row 30.6: the user kept a printer the engine ruled out. Not blocked and never swapped, but Print does not proceed
    // on the inline line alone: the user confirms with the engine's reasons in front of them.
    final ruledOut = ruledOutSelection(shown, printerId);
    if (ruledOut != null) {
      final proceed = await showRuledOutChoiceDialog(context, ruledOut);
      return mounted && proceed;
    }
    // Only re-check the plan that is actually being sent: if the engine
    // suggested another printer and the user kept theirs, there is no plan to
    // confirm for this job.
    if (shown == null || !shown.hasChoice || shown.chosenPrinterId != printerId) return true;
    if (_checkingDecision) return false;
    _checkingDecision = true;
    try {
      // Both request-only facts describe the plan the user was shown, for that
      // printer. They only count for the printer being revalidated now, and two
      // empty ids never count as a match. The rule lives in a pure function so it
      // can be asserted without a widget.
      final memory = decisionMemoryFor(shown: shown, revalidatingPrinterId: printerId);
      final check = await widget.bridge.revalidatePrintDecision(
        printerId: shown.chosenPrinterId,
        trayId: shown.trayId.isEmpty ? null : shown.trayId,
        trayName: shown.trayName.isEmpty ? null : shown.trayName,
        duplex: shown.duplexRaw,
        color: shown.colorRaw,
        pages: _draftValue(draft, 'pageRange', setup.pageRange),
        copies: _copiesFor(setup, draft),
        mediaSize: _payloadValue(draft, 'paperSize'),
        mediaType: _draftValue(draft, 'mediaType', 'Auto'),
        quality: _payloadValue(draft, 'quality'),
        finishing: _draftValue(draft, 'finishing', ''),
        // What this user has already been shown for this plan, so an
        // acknowledged low tray does not re-ask on every Print, and whether it
        // needed confirmation then. Both are absent when the plan was shown for a
        // different printer, or for no printer at all.
        shownWarnings: memory.shownWarnings.isEmpty ? null : memory.shownWarnings,
        previouslyNeedsConfirmation: memory.previouslyNeedsConfirmation,
      );
      if (!mounted) return false;
      // No answer: make no claim and do not block. The user is told the plan
      // was not re-checked, so silence never reads as "compatible".
      if (check == null) {
        ScaffoldMessenger.of(context)
          ..hideCurrentSnackBar()
          ..showSnackBar(SnackBar(
            key: const ValueKey('plan-recheck-unavailable'),
            content: Text(AppLocalizations.of(context).planRecheckUnavailable),
          ));
        return true;
      }
      if (check.valid == true && !check.mustReaskUser) return true;
      final changes = check.changes.isNotEmpty ? check.changes : check.warnings;
      final proceed = await showDecisionChangesDialog(context, changes);
      if (!mounted) return false;
      return proceed;
    } finally {
      _checkingDecision = false;
    }
  }

  /// Honest sheets estimate: copies × actually-selected pages, two pages a
  /// sheet when the job is two-sided. Returns null (unknown) when the core
  /// never reported a usable page count.
  int? estimateSheets(PrintSetupVm setup, int copies, {bool duplex = false}) {
    final pages = setup.supportsPageSelection && setup.selectedPages.isNotEmpty
        ? setup.selectedPages.length
        : setup.pageCount;
    return confirmSheetsEstimate(pages: pages, copies: copies, duplex: duplex);
  }

  bool _lastAttemptHadPin = false;
  /// Row 43.1: the printer's own description of this secure job. Null until the host answers, and
  /// refreshed only when the PIN field goes from empty to filled or back, so typing does not ask
  /// the printer a question per keystroke.
  ReleaseDescriptionVm? _release;
  bool _lastPinState = false;

  /// After a failed or timed-out send: if the engine recorded an uncertain
  /// send for this printer a moment ago, ask what to do. Never guesses pages.
  /// [knownKey]: the engine named the interrupted send itself
  /// (INTERRUPTED_SEND_DECISION_REQUIRED + submissionKey), so no lookup is needed.
  /// Without it (older engine, or a timeout where the reply was lost) the
  /// engine's pending list is checked as a fallback.
  /// The host refused before opening a connection. Says so, offers the fix, and never retries by
  /// itself: the user presses Print again once they changed something.
  Future<void> _showPrintRefusal(String code, String printerId) async {
    final lang = AppLocalizations.of(context).localeName;
    setState(() {
      _submitError = refusalText(lang, code == networkNotConfirmedCode ? 'netBody' : (code == printerSendsFrozenCode ? 'frozenBody' : 'plainBody'));
      _submitting = false;
    });
    await showPrintRefusal(context, widget.bridge, code: code, printerId: printerId, lang: lang);
  }

  Future<void> _offerInterruptedChoice(PrintSetupVm setup, String printerId, {String? knownKey}) async {
    if (!mounted) return;
    final InterruptedSendVm? pending;
    if (knownKey != null && knownKey.isNotEmpty) {
      pending = InterruptedSendVm(
        submissionKey: knownKey,
        printerId: printerId,
        updatedAtMs: DateTime.now().millisecondsSinceEpoch,
      );
    } else {
      if (!_flags.interruptedSendChoice) return;
      pending = InterruptedSendVm.latestFor(
        await widget.bridge.getInterruptedSends(),
        printerId: printerId,
        nowMs: DateTime.now().millisecondsSinceEpoch,
      );
    }
    if (pending == null || !mounted) return;
    // Read once, before the closures below: a local that is assigned after
    // its declaration is not promoted inside them, so `pending` would stay
    // nullable there and the key could not be read.
    final key = pending.submissionKey;
    final preview = widget.bridge.preview;
    final isPdf = preview.mimeType == 'application/pdf' || preview.fileName.toLowerCase().endsWith('.pdf');
    final draft = widget.bridge.printDraft;
    final originalRange = _draftValue(draft, 'pageRange', setup.pageRange);
    final total = preview.totalPages > 0 ? preview.totalPages : (setup.pageCount > 0 ? setup.pageCount : null);
    final lang = AppLocalizations.of(context).localeName;
    // [pending] is what the record said about this send: with unit counts the dialog names
    // them, without them it says it cannot tell. It changes the wording only; the choices
    // and their availability are unchanged.
    final choice = await showInterruptedSendDialog(context,
        canContinue: isPdf,
        totalPages: total,
        send: pending,
        printerName: widget.bridge.printerById(printerId)?.displayName ?? '');
    if (choice == null || !mounted) return;
    // The PIN was cleared after the failed attempt: never re-send a secure job without it.
    if (_lastAttemptHadPin && _pinController.text.isEmpty) {
      setState(() => _submitError = interruptedText(lang, 'pinAgain'));
      return;
    }
    if (choice.kind == InterruptedChoiceKind.resendAll) {
      // Close the interrupted entry only once the new job was accepted: a
      // failed resend must leave the old entry pending.
      await _submit(setup, afterSuccess: () async {
        await widget.bridge.resolveInterruptedSend(submissionKey: key, choice: 'resendAll');
      });
      return;
    }
    if (choice.kind == InterruptedChoiceKind.pageSelection) {
      // The user typed which pages to send. The engine parses and validates it;
      // its reason is shown as received and nothing is submitted on a refusal.
      final plan = await widget.bridge.planResume(
        originalRange: originalRange,
        totalPages: total,
        isPdf: isPdf,
        pageSelection: choice.pages ?? '',
      );
      if (!mounted) return;
      if (plan.invalidSelection) {
        setState(() => _submitError = plan.reason.isNotEmpty
            ? plan.reason
            : interruptedText(lang, 'pagesInvalid'));
        return;
      }
      if (!plan.hasPageSelection) {
        setState(() => _submitError = interruptedText(lang, 'planFailed'));
        return;
      }
      // Pages the first attempt never asked for: warn, and send only if the
      // user says so again.
      if (plan.outsideOriginalSelection.isNotEmpty) {
        final proceed = await showOutsideOriginalSelectionDialog(
          context,
          pages: plan.outsideOriginalSelection,
        );
        if (!mounted || proceed != true) return;
      }
      await _submit(setup, rangeOverride: plan.range, afterSuccess: () async {
        await widget.bridge.resolveInterruptedSend(
          submissionKey: key,
          choice: 'pageSelection',
          pageSelection: plan.range,
          originalRange: originalRange,
          totalPages: total,
        );
      });
      return;
    }
    final page = choice.page!;
    final plan = await widget.bridge.planResume(
      originalRange: originalRange,
      totalPages: total,
      startPage: page,
      isPdf: isPdf,
    );
    if (!mounted) return;
    if (plan.nothingLeft) {
      setState(() => _submitError = interruptedText(lang, 'nothingLeft'));
      return;
    }
    if (!plan.canContinue || !plan.hasRange) {
      setState(() => _submitError = interruptedText(lang, 'planFailed'));
      return;
    }
    await _submit(setup, rangeOverride: plan.range, afterSuccess: () async {
      await widget.bridge.resolveInterruptedSend(
        submissionKey: key,
        choice: 'continueFromPage',
        page: page,
      );
    });
  }

  /// What a finished hold changes ON SCREEN, read from the model's table.
  ///
  /// The secure-print store is not touched here: the bridge watches the hold and
  /// releases it on its own, so the store is cleared even if this screen was
  /// closed long before the hold ended. This method is the visible half only.
  Future<void> _afterHoldEnded(UndoHoldKind kind, String holdId) async {
    try {
      final effects = holdEndEffects(kind);
      if (!effects.isFinal || !mounted) return;
      if (effects.clearPinField) _pinController.clear();
      if (effects.followJob) {
        // The engine registers a dispatched held job under the hold id without
        // its "HOLD_" prefix. A hold id that does not carry the prefix selects
        // nothing, rather than a guessed id.
        final jobId = _traceIdForHold(holdId);
        if (jobId.isNotEmpty) widget.bridge.selectJob(jobId);
      }
    } catch (_) {
      // Nothing here is worth an error on screen: the card already shows the
      // state, and a failed selection only means no job is followed.
    }
  }

  /// The trace id behind a hold id, and only when the engine's naming says so.
  static String _traceIdForHold(String holdId) {
    const prefix = 'HOLD_';
    final id = holdId.trim();
    return id.startsWith(prefix) ? id.substring(prefix.length) : '';
  }

  /// Asks the core what the job holds. A host that cannot answer leaves the job empty, and the
  /// screen then shows the single selected document, which is what such a host will print.
  Future<void> _loadJob() async {
    await widget.bridge.refreshPrintJobState();
    if (!mounted) return;
    setState(() => _jobLoaded = true);
  }

  /// The documents the core says the job holds, in the order it will send them. Empty when the job
  /// is empty or the host never answered.
  List<Map<String, dynamic>> _jobDocuments() {
    final raw = widget.bridge.printJob['documents'];
    if (raw is! List) return const <Map<String, dynamic>>[];
    return raw
        .whereType<Map>()
        .map((document) => Map<String, dynamic>.from(document))
        .toList(growable: false);
  }

  /// The copies the core says this document will print, or [fallback] when the answer carries no
  /// number: a row never shows a count the core did not give.
  int _documentCopies(Map<String, dynamic> document, int fallback) {
    final options = document['options'];
    if (options is Map) {
      final copies = options['copies'];
      if (copies is int && copies > 0) return copies;
    }
    return fallback;
  }

  /// Spec 8.52: the core is told the job's own options, so a document without an override resolves
  /// against the numbers this screen submits instead of the core's defaults. Only a change is sent,
  /// and only when the job has a document to apply it to.
  void _syncJobOptions(Map<String, dynamic> draft, PrintSetupVm setup) {
    if (!_jobLoaded || _jobDocuments().isEmpty) return;
    final copies = _copiesFor(setup, draft);
    final colorMode = _draftValue(draft, 'colorMode', 'AUTO');
    final paperSize = _payloadValue(draft, 'paperSize') ?? '';
    final duplex = _draftValue(draft, 'duplexMode', 'SIMPLEX').toUpperCase();
    // Spec 34.26: the margin is part of what the core is told, so the state this screen reads back
    // resolves each document against the same margin the submit will send. 'none' keeps a real 0
    // apart from no margin in the signature.
    final marginMm = draftMarginMm(draft);
    final key = '$copies|$colorMode|$paperSize|$duplex|${marginMm ?? 'none'}';
    if (key == _jobOptionsKey) return;
    _jobOptionsKey = key;
    widget.bridge
        .setPrintJobOptions(
      copies: copies,
      colorMode: colorMode,
      paperSize: paperSize.isEmpty ? null : paperSize,
      duplex: duplex.contains('DUPLEX') || duplex.contains('TWO'),
    )
        .then((synced) async {
      // The margin goes in its own call: clearing it is a value (present and null), not an omission.
      final marginSynced = await widget.bridge.setJobMargin(marginMm);
      if (!mounted) return;
      setState(() => _jobOptionsSynced = synced && marginSynced);
    });
  }

  /// Spec 8.48: adds the next document to the job. The core answers with the job state, which is
  /// what the rows below show; a refused pick leaves the job as it was.
  Future<void> _addJobDocument() async {
    await widget.bridge.pickPrintSourceAppend();
    if (!mounted) return;
    setState(() {});
  }

  /// Spec 8.49: the order is the user's, and the core moves the document's own options with it.
  Future<void> _moveJobDocument(int fromIndex, int toIndex) async {
    await widget.bridge.movePrintSource(fromIndex, toIndex);
    if (!mounted) return;
    setState(() {});
  }

  /// Spec 8.48: removes one document from the job; the preview and the single-document submit are
  /// untouched by it.
  Future<void> _removeJobDocument(int index) async {
    await widget.bridge.removePrintSource(index);
    if (!mounted) return;
    setState(() {});
  }

  /// Spec 8.52: this document's own copy count. Only this document changes: the job's count and
  /// every other document keep the number they had.
  Future<void> _setDocumentCopies(int index, int copies) async {
    if (copies < kConfirmCopiesMin || copies > kConfirmCopiesMax) return;
    await widget.bridge.setDocumentOptions(index, copies: copies);
    if (!mounted) return;
    setState(() {});
  }

  /// Spec 8.52: does this host carry a per-document page range? The job state answers it: a host
  /// that stores one reports `pageRange` inside a document's options, and a host that does not would
  /// drop the argument without a word. The control is offered only when the answer is yes, so a page
  /// range can never be set here and then ignored at the printer.
  bool _documentRangeSupported() {
    final documents = _jobDocuments();
    if (documents.isEmpty) return false;
    final options = documents.first['options'];
    return options is Map && options.containsKey('pageRange');
  }

  /// This document's own page range, as the core reports it. 'All' is the whole document.
  String _documentRange(Map<String, dynamic> document) {
    final options = document['options'];
    if (options is Map) {
      final range = options['pageRange'];
      if (range is String && range.trim().isNotEmpty) return range.trim();
    }
    return 'All';
  }

  /// Spec 8.52: this document's page range, typed by the user in the same words the setup step
  /// takes ("All", "1-3", "2,5"). Nothing is sent when the field is left empty.
  Future<void> _editDocumentPageRange(int index, String current) async {
    final l10n = AppLocalizations.of(context);
    // No controller: the dialog owns its own text field, and a controller created here would be
    // disposed while the dialog is still animating out.
    var typed = current;
    final chosen = await showDialog<String>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: Text(pfs(l10n.localeName, 'jobPageRangeTitle')),
        content: TextFormField(
          key: ValueKey('job-doc-$index-range-field'),
          initialValue: current,
          autofocus: true,
          onChanged: (value) => typed = value,
          decoration: InputDecoration(
            label: fieldLabel(l10n.setupCustomRange),
            hintText: l10n.setupRangeHint,
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(),
            child: Text(pfs(l10n.localeName, 'jobPageRangeCancel')),
          ),
          FilledButton(
            key: ValueKey('job-doc-$index-range-apply'),
            onPressed: () => Navigator.of(dialogContext).pop(typed.trim()),
            child: Text(pfs(l10n.localeName, 'jobPageRangeApply')),
          ),
        ],
      ),
    );
    if (!mounted || chosen == null || chosen.isEmpty) return;
    await widget.bridge.setDocumentOptions(index, pageRange: chosen);
    if (!mounted) return;
    setState(() {});
  }

  /// Spec 8.48-8.52: the documents this job will send, in the order they go out, the one option a
  /// document can override, and the control that adds the next document. With a single document it
  /// is the same card without the ordering controls: that is where the second one is added.
  Widget _buildJobSection(
    AppLocalizations l10n,
    PrintSetupVm setup,
    Map<String, dynamic> draft,
    bool multiDocumentJob,
  ) {
    final documents = _jobDocuments();
    final jobCopies = _copiesFor(setup, draft);
    final rows = <Widget>[];
    if (documents.isEmpty) {
      // Nothing added yet: the one document that will print is the selected source.
      rows.add(_JobDocumentRow(
        index: 0,
        name: setup.fileName.isNotEmpty ? setup.fileName : l10n.setupFileUnspecified,
        copies: jobCopies,
        copiesEditable: false,
        pages: setup.pageCount,
        pagesKnown: setup.pageCount > 0,
        localeName: l10n.localeName,
        numeralText: widget.bridge.numeralText,
      ));
    } else {
      final rangeSupported = _documentRangeSupported();
      for (var i = 0; i < documents.length; i++) {
        final document = documents[i];
        final name = '${document['fileName'] ?? ''}'.trim();
        final pages = document['pages'];
        rows.add(_JobDocumentRow(
          index: i,
          name: name.isEmpty ? l10n.setupFileUnspecified : name,
          // 8.51: the page count the core reported for this document, and "unknown" when it reported
          // none, so the job's total is never a number the rows cannot add up to.
          pages: pages is int ? pages : 0,
          pagesKnown: document['pagesKnown'] == true && pages is int && pages > 0,
          pageRange: rangeSupported ? _documentRange(document) : '',
          onEditPageRange: rangeSupported && !_submitting
              ? () => _editDocumentPageRange(i, _documentRange(document))
              : null,
          // The core's own answer for this document once this screen has told it the job's options;
          // before that, the job's count, which is what the document would get.
          copies: _jobOptionsSynced ? _documentCopies(document, jobCopies) : jobCopies,
          copiesEditable: _jobOptionsSynced && !_submitting,
          localeName: l10n.localeName,
          numeralText: widget.bridge.numeralText,
          onMoveUp: i > 0 && !_submitting ? () => _moveJobDocument(i, i - 1) : null,
          onMoveDown: i < documents.length - 1 && !_submitting
              ? () => _moveJobDocument(i, i + 1)
              : null,
          onRemove: _submitting ? null : () => _removeJobDocument(i),
          onCopiesChanged:
              _jobOptionsSynced && !_submitting ? (next) => _setDocumentCopies(i, next) : null,
        ));
      }
    }
    return SectionCard(
      title: pfs(l10n.localeName, 'jobDocumentsTitle'),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (var i = 0; i < rows.length; i++) ...[
            if (i > 0) const SizedBox(height: 10),
            rows[i],
          ],
          if (multiDocumentJob) ...[
            const SizedBox(height: 10),
            Text(
              pfs(l10n.localeName, 'jobOrderNote'),
              style: Theme.of(context).textTheme.labelSmall,
            ),
          ],
          const SizedBox(height: 12),
          OutlinedButton.icon(
            key: const Key('job-add-document'),
            onPressed: _submitting ? null : _addJobDocument,
            style: OutlinedButton.styleFrom(minimumSize: const Size(0, 48)),
            icon: const Icon(Icons.library_add_outlined),
            label: Text(pfs(l10n.localeName, 'jobAddDocument')),
          ),
        ],
      ),
    );
  }

  /// The arguments a job submit sends. The job-wide options are exactly the ones the
  /// single-document path sends, so a document without an override prints with the settings on
  /// screen. The undo window is left off: it holds one document, and a job sends several in a row.
  Map<String, dynamic> _jobSubmitArguments({
    required String printerId,
    required int copies,
    required String protocol,
    required String orientation,
    String? paperSize,
    required String paperSource,
    String? quality,
    required String colorMode,
    required String duplexMode,
    /// 34.11: the finishing the person chose, in the app's own vocabulary. Null or empty is
    /// "nobody chose one", and the host then sends no finishings attribute at all.
    String? finishing,
    required String scalingMode,
    required String mediaType,
    required String pageRange,
    String? requestTraceId,
    String? decisionId,
    int? marginMm,
    int? pagesPerSheet,
    bool planConfirmed = false,
    bool? planNeedsConfirmation,
    // 38.21: the screen's answer to the office text-route question. Required, not
    // defaulted: a call site that forgets it must not compile, because an absent
    // answer is what the engine falls back on and this screen never leaves it
    // absent.
    required bool officeTextApproved,
  }) {
    return <String, dynamic>{
      if (requestTraceId != null && requestTraceId.isNotEmpty) 'requestTraceId': requestTraceId,
      if (decisionId != null && decisionId.isNotEmpty) 'decisionId': decisionId,
      // 30.2 stage B: carried on every document's own submit, so a job's plans are as answered as a
      // single document's. Only ever sent as true; absent already means nobody confirmed.
      if (planConfirmed) 'planConfirmed': true,
      // 34.11: absent when nothing was chosen, so the engine can tell "no finishing asked for"
      // from "a finishing was named" - an empty string would be the second fact said badly.
      if (finishing != null && finishing.trim().isNotEmpty) 'finishing': finishing.trim(),
      if (planNeedsConfirmation != null) 'planNeedsConfirmation': planNeedsConfirmation,
      // 38.21: always present on a job, true or false. Absent means "no answer of
      // its own" and the engine then falls back to the plan's confirmation, which
      // is the defect this screen removes; false is a real answer, not a blank.
      'officeTextApproved': officeTextApproved,
      'printerId': printerId,
      'copies': copies,
      'protocol': protocol,
      'orientation': orientation,
      if (paperSize != null && paperSize.trim().isNotEmpty) 'paperSize': paperSize.trim(),
      'paperSource': paperSource,
      if (quality != null && quality.trim().isNotEmpty) 'quality': quality.trim(),
      'colorMode': colorMode,
      'duplexMode': duplexMode,
      'scalingMode': scalingMode,
      'mediaType': mediaType,
      'pageRange': pageRange,
      // Spec 34.26: always present, null when the user asked for no margin. The job's margin is one
      // number for every document, so it rides here and not in a document's own options.
      'marginMillimetres': marginMm,
      // Spec 6.19: the job's pages per side, on the same rule - always present, null when the user asked
      // for nothing, so the host can tell "no choice" from "one-up" if it ever needs to.
      'pagesPerSheet': pagesPerSheet,
    };
  }

  /// What the job's own answer means. Only complete = true counts as the whole job printing;
  /// anything else says which document stopped the run and that the ones after it were not sent.
  /// Returns true when every document printed, so the caller clears the secure-print field.
  Future<bool> _finishJobSubmit(Map<String, dynamic> response, AppLocalizations l10n) async {
    final complete = response['complete'] == true;
    final printed = response['printedDocuments'];
    final total = response['documentCount'] ?? _jobDocuments().length;
    if (complete) {
      final jobId = '${response['lastJobId'] ?? ''}'.trim();
      // Nothing to clear on a screen that is already gone, and a disposed controller must not be
      // touched: a job that printed is still not worth a crash on the way out.
      if (!mounted) return false;
      setState(() => _submitting = false);
      if (jobId.isNotEmpty) widget.bridge.selectJob(jobId);
      widget.setSection(AppSection.liveJob);
      return true;
    }
    final stopped = '${response['stoppedAtFileName'] ?? ''}'.trim();
    // The code and the host's own words stay in the log for a bug report; the screen says what the
    // user can act on instead.
    // The log keeps the outcome as its own field, beside the message it used to be prefixed to.
    debugPrint('[print_confirm] job stopped at ${response['stoppedAtIndex']} '
        '(${response['stoppedOutcome'] ?? ''}): '
        '${response['stoppedReason']} (printed $printed/$total)');
    if (!mounted) return false;
    setState(() {
      _submitting = false;
      // A document may already have printed: the next Print asks about the printer first.
      _needsPrinterAck = true;
      // 51.123's sibling on the job path: a document the printer refused is worded from the printer's own
      // keyword, and the line keeps the two facts the raw reason carried - which document stopped and how
      // many printed. A failure that named no code keeps the sentence it always had.
      final stoppedCode = '${response['stoppedCode'] ?? ''}'.trim();
      _submitError = stoppedCode == printerRejectedCode
          ? jobStoppedRejectedText(
              l10n.localeName,
              fileName: stopped,
              keyword: '${response['stoppedKeyword'] ?? ''}'.trim(),
              printed: printed is int ? printed : 0,
              total: total is int ? total : _jobDocuments().length,
            )
          : (stopped.isEmpty
              ? pfs(l10n.localeName, 'jobStoppedUnknown')
              : pfsFmt(l10n.localeName, 'jobStoppedAt', values: {
                  'name': stopped,
                  'printed': '${printed ?? 0}',
                  'total': '$total',
                }));
    });
    return false;
  }

  Future<void> _runFromController() async {
    final setup = await _ensureSetupFuture();
    if (!mounted) return;
    final printer = widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');
    // 38.21: the card's own Print is the same gate as the button's, so an
    // unanswered text route stops it here too. One rule, both entry points.
    if (!(setup.canSubmit &&
        printer != null &&
        printerPrintGate(printer) == PrinterPrintGate.allowed &&
        !_submitting &&
        _holdId == null &&
        (!_officeTextAsks || _officeTextAnswer != null))) {
      return;
    }
    await _submitWithAck(setup);
  }

  void _publish(bool canSubmitNow) {
    final c = widget.controller;
    if (c == null) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      c.canSubmit.value = canSubmitNow;
      c.error.value = _submitError;
      c.busy.value = _submitting;
    });
  }

  /// 38.21: the answer this submit carries. Always explicit - absent is the defect
  /// this screen removes:
  ///  - not a TEXT route: false, there is nothing to approve;
  ///  - TEXT route the host's policy already approves (needsUserApproval false): true,
  ///    because the host decided the text print, and a false would make the engine
  ///    refuse a job the host was willing to make;
  ///  - TEXT route that asked: the user's own yes, and the gate keeps Print off until
  ///    it exists.
  bool get _officeTextApproved =>
      _officeTextRoute && (!_officeTextAsks || _officeTextAnswer == true);

  /// 38.21: the user's answer to the text-route question. Only a yes is recorded
  /// as an answer, and it is keyed to the document on screen: the send then
  /// carries officeTextApproved = true and the engine's own text route runs.
  void _approveOfficeText() {
    setState(() {
      _officeTextKey = _ackIdentity() ?? '';
      _officeTextAnswer = true;
    });
  }

  /// 38.21: the other answer. It leaves the question unanswered - so Print stays
  /// off and nothing is sent, which is the whole point of the ask - and takes the
  /// user back to the file, which is what the button promises.
  void _chooseAnotherFileForOfficeText() {
    setState(() => _officeTextAnswer = null);
    widget.setSection(AppSection.printSource);
  }

  /// Print, with the acknowledgement a job that may have printed requires.
  /// Cancelling leaves everything as it was: the PIN text stays, the banner
  /// stays, and nothing is sent.
  Future<void> _submitWithAck(PrintSetupVm setup) async {
    if (_needsPrinterAck) {
      final checked = await showPrinterAckDialog(
        context,
        languageCode: AppLocalizations.of(context).localeName,
      );
      if (!mounted || !checked) return;
      setState(() => _needsPrinterAck = false);
    }
    await _submit(setup);
  }

  Future<void> _submit(
    PrintSetupVm setup, {
    String? rangeOverride,
    Future<void> Function()? afterSuccess,
  }) async {
    final l10n = AppLocalizations.of(context);
    // Explicit selection only — never printers.first.
    final printerId = widget.bridge.selectedPrinterId ?? '';
    if (printerId.isEmpty) {
      setState(() => _submitError = l10n.confirmNoPrinter);
      return;
    }

    final draft = widget.bridge.printDraft;
    // Nothing is sent on a plan that changed without the user seeing it.
    if (!await _decisionStillValid(printerId, setup, draft)) return;
    // 30.2 stage B: this button is the human's answer to the plan it shows, and the decision he was
    // shown says whether it needed one. Only claimed for the printer the plan was shown for - two
    // different printers are two different plans.
    final shownDecision = _shownDecision;
    final planNeedsConfirmation =
        shownDecision != null && shownDecision.hasChoice && shownDecision.chosenPrinterId == printerId
            ? shownDecision.needsUserConfirmation
            : null;
    final protocol = _draftValue(draft, 'protocol', 'AUTO');
    final pin = securePrintFieldAvailable(flags: _flags, protocol: protocol) ? _pinController.text : '';
    _lastAttemptHadPin = pin.isNotEmpty;
    final traceId = pin.isEmpty ? null : 'ui-${DateTime.now().microsecondsSinceEpoch}';
    // Row 43.2/51.87: a job that was asked to be held must not leave as an ordinary send when the hold
    // cannot happen. Three answers stop it here, each with its own reason, and none of them is silent:
    // - refused: the printer said it does not hold a job, so this is the printer's own refusal;
    // - needsDecision: the host says something is still missing before the job can be held, and the line
    //   above names it; the send waits rather than printing now unheld;
    // - unrecognized: the host sent a hold value this build cannot read. That is not a refusal - the app
    //   does not claim one the printer never made - and it is not "no hold" either, so the screen says it
    //   cannot verify the hold instead of sending the job as an ordinary print.
    if (pin.isNotEmpty) {
      final hold = _release?.hold;
      final holdBlock = hold == HoldState.refused
          ? securePrintText(l10n.localeName, 'errNoHold')
          : hold == HoldState.needsDecision
              ? securePrintText(l10n.localeName, 'errNeedsDecision')
              : hold == HoldState.unrecognized
                  ? securePrintText(l10n.localeName, 'errHoldUnreadable')
                  : null;
      if (holdBlock != null) {
        setState(() => _submitError = holdBlock);
        return;
      }
    }
    setState(() {
      _submitting = true;
      _submitError = null;
      _certTrust = PrintTrustStep.notRequired;
      _certStatus = null;
      // A card from the previous job describes that job, not this one.
      _cardHoldId = null;
      _cardKind = null;
    });
    // PIN lifetime: the engine reads the PIN from its in-memory store at
    // DISPATCH, when the hold's timer fires, not inside submitPrintPlan.
    //  - [settled]: the submit call came back with a real outcome. Only then may
    //    the engine hold be dropped; a timeout leaves the call in flight, so the
    //    hold is left to expire on the engine instead. A held submit is NOT
    //    settled: its PIN is still ahead of it, so the store stays until the
    //    hold reaches CANCELLED, FAILED or DISPATCHED (_afterHoldEnded).
    //  - [sent]: something actually printed. Only then may the field be cleared;
    //    any other outcome keeps the text so a retry cannot go out without it.
    var settled = false;
    var sent = false;
    try {
      // Announce the in-flight submit so nothing else opens a dialog on top of it.
      // First statement inside the try: nothing can run between the flag going up
      // and the finally that takes it down. Counted, so a resend inside a submit
      // does not clear it early.
      widget.bridge.beginSubmit();
      if (traceId != null) {
        final code = await widget.bridge.setSecurePrint(
          requestTraceId: traceId,
          pin: pin,
          // Row 43.2: the printer's own keyword, and only the one it listed. Empty when it never
          // offered "indefinite", so the job is held by the PIN alone instead of on a guess.
          holdUntil: _release?.holdUntil ?? '',
          protocol: protocol,
          // 51.87: this job was asked to be held (a PIN is what asks). The host records that intent against
          // the trace id before it judges the values, so a hold it cannot honour is refused at submit
          // instead of printing as an ordinary job - the guard is no longer only this screen's memory.
          holdRequested: true,
        );
        if (code != null) {
          // Nothing was sent: never fall back to printing without the PIN.
          if (!mounted) return;
          setState(() {
            _submitError = securePrintErrorText(l10n.localeName, code);
            _submitting = false;
          });
          return;
        }
      }
      // The engine's decision trail: record what this print is about to use and
      // carry its id on the submit, so the job and the decision it followed are
      // one record. Optional — a host that cannot write a record still prints.
      // A job is several documents, and the record is written for one: sending its id with a job
      // would claim the job is the print the record describes, so a job submits without one.
      // Spec 8.48/8.51: with more than one document the confirm step submits the job, which sends
      // them in the order shown; with one it takes the single-source path, exactly as before.
      final submitsJob = _jobDocuments().length >= 2;
      final decisionId = submitsJob
          ? null
          : await _decisionIdFor(printerId, setup, draft, rangeOverride);
      if (!mounted) return;
      // 20s watchdog: a wedged host must surface as an honest inline failure
      // and re-enable the submit button, never leave it disabled forever.
      final Map<String, dynamic> response;
      if (submitsJob) {
        response = await widget.bridge
                .submitPrintJob(_jobSubmitArguments(
                  printerId: printerId,
                  copies: _copiesFor(setup, draft),
                  protocol: _draftValue(draft, 'protocol', 'AUTO'),
                  orientation: _draftValue(draft, 'orientation', 'PORTRAIT'),
                  paperSize: _payloadValue(draft, 'paperSize'),
                  paperSource: _draftValue(draft, 'paperSource', 'AUTO'),
                  quality: _payloadValue(draft, 'quality'),
                  colorMode: _draftValue(draft, 'colorMode', 'AUTO'),
                  duplexMode: _draftValue(draft, 'duplexMode', 'SIMPLEX'),
                  finishing: _draftValue(draft, 'finishing', ''),
                  scalingMode: _draftValue(draft, 'scalingMode', ''),
                  mediaType: _draftValue(draft, 'mediaType', 'Auto'),
                  pageRange: rangeOverride ?? _draftValue(draft, 'pageRange', setup.pageRange),
                  requestTraceId: traceId,
                  decisionId: decisionId,
                  marginMm: draftMarginMm(draft),
                  pagesPerSheet: (draft['pagesPerSheet'] as num?)?.toInt(),
                  planConfirmed: true,
                  planNeedsConfirmation: planNeedsConfirmation,
                  officeTextApproved: _officeTextApproved,
                ))
                .timeout(const Duration(seconds: 20)) ??
            const <String, dynamic>{};
      } else {
        response = await widget.bridge
            .submitPrintPlan(
          printerId: printerId,
          copies: _copiesFor(setup, draft),
          protocol: _draftValue(draft, 'protocol', 'AUTO'),
          orientation: _draftValue(draft, 'orientation', 'PORTRAIT'),
          paperSize: _payloadValue(draft, 'paperSize'),
          paperSource: _draftValue(draft, 'paperSource', 'AUTO'),
          quality: _payloadValue(draft, 'quality'),
          colorMode: _draftValue(draft, 'colorMode', 'AUTO'),
          duplexMode: _draftValue(draft, 'duplexMode', 'SIMPLEX'),
                  finishing: _draftValue(draft, 'finishing', ''),
          scalingMode: _draftValue(draft, 'scalingMode', ''),
          mediaType: _draftValue(draft, 'mediaType', 'Auto'),
          pageRange: rangeOverride ?? _draftValue(draft, 'pageRange', setup.pageRange),
          requestTraceId: traceId,
          decisionId: decisionId,
          holdSeconds: _holdSeconds,
          marginMm: draftMarginMm(draft),
          pagesPerSheet: (draft['pagesPerSheet'] as num?)?.toInt(),
          planConfirmed: true,
          planNeedsConfirmation: planNeedsConfirmation,
          // 38.21: the second submit path, and the same explicit answer. Missing
          // it here would reproduce the defect on the single-document path.
          officeTextApproved: _officeTextApproved,
        ).timeout(const Duration(seconds: 20));
      }
      if (!mounted) return;

      // A job answers with what printed and what did not, never with submitted = true: its own
      // answer decides, and the single-document branches below never see it.
      if (submitsJob) {
        settled = true;
        sent = await _finishJobSubmit(response, l10n);
        return;
      }

      // A held submit is not a failure: the engine accepted the job and is
      // holding it, so it must never reach the error branches below.
      //
      // The flag is read tolerantly (true, 1 or "true"): a host that serialises
      // a boolean as a string still means the job is held, and reading that as
      // "not held" would report a sent job that is only being held.
      if (undoHeldFlag(response['held'])) {
        final holdId = '${response['holdId'] ?? ''}'.trim();
        // Deliberately NOT settled: the call is over, the job is not. The engine
        // reads the secure-print PIN at dispatch, when the hold's timer fires,
        // so clearing the store or the field here would drop the PIN before it
        // was ever used.
        // The engine reads the PIN at dispatch, so the store is tracked by the
        // bridge until the hold ends. With no hold id nothing can report that
        // end, so nothing is tracked: the store is left to the engine's own
        // expiry rather than cleared blind while the job may still be sent.
        widget.bridge.trackHeldJob(holdId, traceId);
        setState(() {
          _submitting = false;
          _holdId = holdId.isEmpty ? null : holdId;
          _cardHoldId = holdId.isEmpty ? null : holdId;
          _cardKind = holdId.isEmpty ? null : UndoHoldKind.held;
          _holdSetup = setup;
          _holdPrinterId = printerId;
          if (holdId.isEmpty) {
            // Held, but with no handle: there is nothing here to undo, so this
            // cannot be shown as a hold the user can cancel.
            _submitError = undoHoldText(l10n.localeName, 'heldNoHandle');
          }
        });
        return;
      }

      settled = true;

      // Only an explicit submitted == true counts as sent.
      if (response['submitted'] != true) {
        if (response['error'] == kInterruptedSendDecisionRequired) {
          setState(() {
            _submitError = interruptedText(l10n.localeName, 'title');
            _submitting = false;
          });
          await _offerInterruptedChoice(setup, printerId, knownKey: '${response['submissionKey'] ?? ''}');
          return;
        }
        // The Print-Job gate: a self-signed printer with no trusted pin. The
        // engine refuses BEFORE it opens a connection, so nothing was sent and
        // there is no job to track or acknowledge. This is the first step of the
        // fix, not a failure: read the certificate now so the fingerprint can
        // sit under the refusal, and let a failed read be its own case.
        final trustCode = '${response['error'] ?? ''}';
        if (kPrintTrustRequiredCodes.contains(trustCode)) {
          TlsPinStatusVm? certStatus;
          var certRead = false;
          try {
            certStatus = TlsPinStatusVm.fromMap(
                await widget.bridge.getTlsPinStatus(printerId));
            certRead = true;
          } catch (e) {
            // A status call that threw says nothing about the certificate.
            debugPrint('[print_confirm] cert status read failed: $e');
          }
          if (!mounted) return;
          final step = printTrustStepFor(trustCode,
              statusRead: certRead, status: certStatus);
          setState(() {
            _certTrust = step;
            _certStatus = certStatus;
            _submitError = tlsPinText(
                l10n.localeName,
                step == PrintTrustStep.showFingerprint
                    ? 'printNeedsTrust'
                    : 'printNoFingerprint');
            _submitting = false;
          });
          return;
        }
        // One resolution for every failed submit, in print_refusal.dart: it decides the sentence and
        // whether the job may have printed. The five lists this used to keep here are gone, because a
        // code missing from a list on this screen was a refusal worded as the wrong sentence (an
        // Office refusal arriving as a response fell all the way through to "may have printed").
        final words = printFailureWords(l10n.localeName, response);
        if (words.refusalDialogCode.isNotEmpty) {
          // B4 refusals (plaintext document, network not confirmed, printer sends frozen) carry a
          // choice, so they are answered by the dialog that offers it.
          await _showPrintRefusal(words.refusalDialogCode, printerId);
          return;
        }
        // The code and the host message stay in the log for a bug report; the screen shows the sentence.
        debugPrint('[print_confirm] submit failed: code=${response['error']} '
            'message=${response['message'] ?? ''}');
        setState(() {
          _submitError = words.text;
          _submitting = false;
          _needsPrinterAck = words.needsPrinterAck;
        });
        return;
      }

      sent = true;
      // Track the real job/request id so the live monitor watches THIS job.
      final jobMap = response['job'];
      final jobId = jobMap is Map && jobMap['id'] != null
          ? jobMap['id'].toString()
          : (response['requestId']?.toString() ?? response['jobId']?.toString() ?? '');
      setState(() => _submitting = false);
      // The user is told when the engine used another protocol than the one chosen.
      final chosenProtocol = _draftValue(draft, 'protocol', 'AUTO');
      final usedProtocol = '${response['effectiveProtocol'] ?? ''}';
      if (usedProtocol.isNotEmpty && chosenProtocol != 'AUTO' && usedProtocol != chosenProtocol && mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(
          content: Text(protocolFallbackText(l10n.localeName, chosenProtocol, usedProtocol)),
        ));
      }
      if (afterSuccess != null) await afterSuccess();
      if (jobId.isNotEmpty) {
        widget.bridge.selectJob(jobId);
      }
      widget.setSection(AppSection.liveJob);
    } catch (e) {
      // A call that threw or timed out may still be in flight on the engine side,
      // so this is not a proven no-send either. Same unconfirmed line and the
      // same acknowledgement; the exception itself goes to the log only.
      debugPrint('[print_confirm] submit threw: $e');
      if (!mounted) return;
      // 8.53: an Office file the host refused before it sent anything. The host sends the case as a key
      // and the values its sentence speaks, and the table words them in the language the app is
      // speaking; without this the card showed the host's own Arabic paragraph to a reader of English.
      // The refusal is worded here, not the claim about printing: "nothing was sent" is a statement
      // about the printer and it stays behind notSentCodes, which this does not touch.
      // Same resolution as the response path, on the exception: an Office refusal that arrived as a
      // throw was the only shape that got its key worded, and it was worded here. Now both shapes are
      // worded by the same function, so the two paths cannot disagree about the same failure.
      final words = printFailureWords(l10n.localeName, e);
      if (words.refusalDialogCode.isNotEmpty) {
        await _showPrintRefusal(words.refusalDialogCode, printerId);
        return;
      }
      setState(() {
        _submitError = words.text;
        _submitting = false;
        _needsPrinterAck = words.needsPrinterAck;
      });
      // A call that threw proves nothing about the printer, so the next Print asks about it first.
      if (words.needsPrinterAck) await _offerInterruptedChoice(setup, printerId);
    } finally {
      widget.bridge.endSubmit();
      if (traceId != null) {
        // A settled call is over: dropping the hold is safe. A timed-out or
        // failed call may still be in flight, so its hold is left alone.
        if (settled) widget.bridge.clearSecurePrint(traceId);
        if (sent) _pinController.clear();
      }
    }
  }

  /// 51.96: one plan line, worded in this screen's language, or the host's own line for a code this build does
  /// not know. The key names the line rather than its position, so a test can find it by what it is.
  Widget _planLine(AppLocalizations l10n, Map line) {
    final code = '${line['code'] ?? ''}';
    final text = planLineText(l10n, code, (line['params'] as Map?) ?? const {});
    final label = text?.label ?? '${line['label']}';
    final value = text?.value ?? '${line['value']}';
    // The key names the line only when the host sent a code: a payload from an older host has none, and two
    // lines without a code would then share one key and Flutter refuses the Column (duplicate keys).
    return Text('$label: $value', key: code.isEmpty ? null : Key('documentPlan.line.$code'));
  }

  /// 51.68: one finding line, worded in this screen's language. A code this build cannot word produces no line at
  /// all: the host's sentence is in the host's language, so printing it would be the defect this row is about.
  Widget? _findingLine(AppLocalizations l10n, Map finding) {
    final code = '${finding['code']}';
    final text = findingText(l10n, code, (finding['params'] as Map?) ?? const {});
    if (text == null) return null;
    return Text('${text.message} ${text.fix}', key: Key('documentPlan.$code'));
  }

  @override
  Widget build(BuildContext context) {
    // A different printer or document is a different job: an acknowledgement
    // about the last one does not carry over to it. Idempotent plain assignment
    // with no setState, so it does not depend on a parent building a new widget
    // and a repaint cannot wipe the acknowledgement: it changes only when the
    // identity really changed.
    final identity = _ackIdentity();
    // An incomplete identity keeps the old key: it is not a different job, it is
    // the same job not fully loaded.
    if (identity != null && identity != _ackKey) {
      _ackKey = identity;
      _needsPrinterAck = false;
    }
    // 38.21: the engine's route for this file, read from the bridge on every
    // build so the question follows the document instead of a copy that can go
    // stale. An answer belongs to one document: the moment this is another one,
    // it is dropped, because a yes given for one file must never approve another.
    _officeTextRoute = widget.bridge.officeRoute == 'TEXT';
    // 38.21: the ask is the host's decision, not the screen's. needsUserApproval is
    // the host's own answer for this file and printer; where it is not sent (an
    // older host, or the recorded-outcome answer for a job that already ran) the
    // screen asks on any TEXT route, which is the side that cannot print something
    // the user did not agree to.
    _officeTextAsks = _officeTextRoute && (widget.bridge.officeNeedsApproval ?? true);
    final officeTextKey = _officeTextAsks ? (identity ?? '') : '';
    if (officeTextKey != _officeTextKey) {
      _officeTextKey = officeTextKey;
      _officeTextAnswer = null;
    }
    final l10n = AppLocalizations.of(context);
    // Explicit selection only. Null → prompt, never printers.first.
    final printer = widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');

    return SafeArea(
      child: FutureBuilder<PrintSetupVm>(
        future: _ensureSetupFuture(),
        builder: (context, snapshot) {
          if (snapshot.connectionState == ConnectionState.waiting) {
            return const LoadingPane(
              arLabel: 'جارٍ تجهيز ملخص الطباعة…',
              enLabel: 'Preparing the print summary…',
            );
          }
          final setup = snapshot.data;
          if (setup == null) {
            return Center(child: Text(l10n.confirmLoadFailed));
          }

          final freshDraft = widget.bridge.printDraft.isEmpty;
          widget.bridge.initializePrintDraft(setup);
          // 50.4, share one-tap: the card starts from the last confirmed print of
          // this kind on this printer. Only here (embedded), once per fresh draft.
          if (freshDraft && widget.embedded) {
            seedDraftFromHost(widget.bridge, setup, stillValid: () => mounted)
                .then((changed) {
              if (changed && mounted) setState(() {});
            });
          }
          final draft = widget.bridge.printDraft;
          // Spec 8.52: the job's own options follow the draft, so the per-document numbers this
          // screen shows are the ones the core would send.
          _syncJobOptions(draft, setup);
          final multiDocumentJob = _jobDocuments().length >= 2;
          final copies = _copiesFor(setup, draft);
          final sheets = estimateSheets(setup, copies,
              duplex: _draftValue(draft, 'duplexMode', 'SIMPLEX')
                  .toUpperCase()
                  .contains('DUPLEX'));
          // A job's total is the core's own: the single-source estimate counts one document, and
          // showing it beside a job of three would be a number that is not what prints.
          final jobTotalSheets = multiDocumentJob ? widget.bridge.printJob['totalSheets'] : null;
          final shownSheets =
              multiDocumentJob ? (jobTotalSheets is int ? jobTotalSheets : null) : sheets;
          // 8.51: the job's own page total, from the core: the documents it holds, added up in the
          // order they will print. Null when the core could not count one of them, and then the
          // screen says unknown rather than a number it made up.
          final jobPagesRaw = multiDocumentJob ? widget.bridge.printJob['totalPages'] : null;
          final jobTotalPages = jobPagesRaw is int ? jobPagesRaw : null;
          // A held job still belongs to the app: sending another one behind it
          // is how a duplicate page comes out of the printer.
          // 38.21: a text route nobody answered keeps Print off. The answer is
          // part of this one expression, so the disabled button and the answer
          // cannot drift apart.
          // 50.99: the same gate the card uses. A printer that answers and reports ERROR is not a printer that will
          // print, and this button must not accept a press it knows the device will not honour.
          final gate = printer == null ? null : printerPrintGate(printer);
          // 51.61: the door's answer travels with the flow and lands in this same expression, so the disabled
          // button and the reason it is off cannot drift apart. The source screen already said it in words; this
          // is the half that makes it hold. It lifts by itself when the person changes the printer.
          final doorRefusal = quickPrintDoorRefusal.value;
          final doorBlocks = quickPrintDoorBlocksSubmit(
            doorRefusal,
            selectedPrinterName: printer?.displayName ?? '',
            selectedIsDefault: printer?.isDefault ?? false,
          );
          final canSubmitNow = setup.canSubmit &&
              printer != null &&
              gate == PrinterPrintGate.allowed &&
              !doorBlocks &&
              !_submitting &&
              _holdId == null &&
              // A job the engine already sent is with the printer. Sending the same document again
              // behind it is the duplicate this screen must not offer; the card is dismissed first.
              _cardKind != UndoHoldKind.dispatched &&
              (!_officeTextAsks || _officeTextAnswer != null);
          _publish(canSubmitNow);

          return Stack(
            children: [
              ListView(
                padding: const EdgeInsets.all(20),
                children: [
                  const PrintFlowStepper(current: PrintFlowStep.confirm),
                  const SizedBox(height: 20),
                  SectionHeader(
                    title: l10n.confirmTitle,
                    subtitle: l10n.confirmSubtitle,
                  ),
                  // Row 50.81: the same sentence the setup screen carries, at the place the user
                  // actually commits. A line and not a dialog: the choice is already made, and what
                  // the user needs here is to be told, not stopped.
                  ColourNoticeBanner(
                    bridge: widget.bridge,
                    locale: l10n.localeName,
                  ),
                  const SizedBox(height: 24),
                  // Printer identity card — the explicitly selected device.
                  GlassCard(
                    padding: const EdgeInsets.all(20),
                    child: printer == null
                        ? Column(
                            children: [
                              InlineBanner(
                                variant: InlineBannerVariant.warning,
                                message: l10n.confirmNoPrinter,
                              ),
                              const SizedBox(height: 16),
                              PremiumButton(
                                isFullWidth: false,
                                onPressed: () => widget.setSection(AppSection.discoveryResults),
                                label: pfs(l10n.localeName, 'confirmSelectPrinterCta'),
                                icon: Icons.print_rounded,
                              ),
                            ],
                          )
                        : Row(
                            children: [
                              Container(
                                padding: const EdgeInsets.all(12),
                                decoration: BoxDecoration(
                                  gradient: TolbaGradients.brand,
                                  borderRadius: BorderRadius.circular(TolbaRadius.md),
                                ),
                                child: const Icon(Icons.print_rounded, color: Colors.white),
                              ),
                              const SizedBox(width: 16),
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(
                                      l10n.confirmLabelPrinter,
                                      style: Theme.of(context).textTheme.labelSmall,
                                    ),
                                    const SizedBox(height: 2),
                                    Text(
                                      printer.displayName,
                                      style: const TextStyle(
                                          fontWeight: FontWeight.w900, fontSize: 17),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    if (printer.ipAddress.isNotEmpty) ...[
                                      const SizedBox(height: 2),
                                      Text(
                                        printer.ipAddress,
                                        style: const TextStyle(
                                            fontFamily: 'monospace',
                                            fontSize: 12,
                                            fontWeight: FontWeight.w700),
                                      ),
                                    ],
                                  ],
                                ),
                              ),
                            ],
                          ),
                  ),
                  const SizedBox(height: 12),
                  FutureBuilder<Map<String, dynamic>>(
                    future: _ensureBusyFuture(setup, copies),
                    builder: (context, busySnapshot) {
                      final data = busySnapshot.data;
                      if (data == null || data['ok'] != true) {
                        return const SizedBox.shrink();
                      }
                      final alternative = data['alternative'];
                      final text = alternative is Map
                          ? (alternative['textAr']?.toString() ?? '')
                          : (data['reasonAr']?.toString() ?? '');
                      if (text.isEmpty) return const SizedBox.shrink();
                      return Padding(
                        padding: const EdgeInsets.only(bottom: 12),
                        child: GlassCard(
                          padding: const EdgeInsets.all(14),
                          child: Row(children: [
                            const Icon(Icons.hourglass_bottom),
                            const SizedBox(width: 12),
                            Expanded(
                              child: Text(text, key: const Key('confirm.busyNotice')),
                            ),
                          ]),
                        ),
                      );
                    },
                  ),
                  const SizedBox(height: 4),
                  FutureBuilder<Map<String, dynamic>>(
                    future: _ensureCostFuture(setup, copies),
                    builder: (context, costSnapshot) {
                      final cost = costSnapshot.data;
                      if (cost == null || cost['available'] != true) return const SizedBox.shrink();
                      final amount = cost['total']?.toString() ?? '';
                      final currency = cost['currency']?.toString() ?? '';
                      final basis = cost['basis']?.toString() ?? 'ESTIMATED';
                      if (amount.isEmpty) return const SizedBox.shrink();
                      return GlassCard(
                        padding: const EdgeInsets.all(16),
                        child: Row(children: [
                          const Icon(Icons.payments_outlined),
                          const SizedBox(width: 12),
                          Expanded(
                            child: Text(l10n.localeName == 'ar'
                                ? 'التكلفة التقديرية: $amount $currency\nالأساس: $basis'
                                : 'Estimated cost: $amount $currency\nBasis: $basis'),
                          ),
                        ]),
                      );
                    },
                  ),
                const SizedBox(height: 24),
                Builder(builder: (context) {
                  final wcPreview = widget.bridge.preview;
                  final wcDraft = widget.bridge.printDraft;
                  final wcDuplex = _draftValue(wcDraft, 'duplexMode', 'SIMPLEX').toUpperCase();
                  return WasteCheckSection(
                    sourceKey: '${wcPreview.fileName}|${wcPreview.mimeType}|${wcPreview.totalPages}',
                    totalPages: wcPreview.totalPages,
                    selectedPages: wcPreview.selectedPages,
                    pageRange: wcPreview.pageRange,
                    pageSelectionSupported: wcPreview.pageSelectionSupported,
                    copies: _copiesFor(setup, wcDraft),
                    duplex: wcDuplex.contains('DUPLEX') || wcDuplex.contains('TWO'),
                    detect: widget.bridge.detectBlankPages,
                    applyRange: (r) async {
                      await widget.bridge.setPreviewPageRange(r);
                      if (mounted) setState(() {});
                    },
                    localeName: l10n.localeName,
                  );
                }),
                const SizedBox(height: 16),
                FutureBuilder<Map<String, dynamic>?>(
                  future: _documentReview(),
                  builder: (context, snapshot) {
                    final review = snapshot.data;
                    if (review == null) return const SizedBox.shrink();
                    final lines = (review['lines'] as List?) ?? const [];
                    final findings = (review['findings'] as List?) ?? const [];
                    return SectionCard(
                      key: const Key('documentPlan.review'),
                      title: l10n.localeName == 'ar' ? 'خطة المستند والتوافق' : 'Document plan and compatibility',
                      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                        // 51.96: the line is worded here, from its code and the values it names. The host's own
                        // label and value are the fallback only for a code this build does not know.
                        for (final line in lines) _planLine(l10n, line as Map),
                        // 51.68: each finding is worded here, in this screen's language, from the code and the
                        // parameters the host sent. It used to print the host's own sentence and fix, which are
                        // composed on the host in the host's language, with the code used only as this key.
                        ...findings
                            .map((f) => _findingLine(l10n, f as Map))
                            .whereType<Widget>(),
                      ]),
                    );
                  },
                ),
                // Settings summary.
                  SectionCard(
                    title: l10n.confirmSummaryTitle,
                    accentHairline: true,
                    child: Column(
                      children: [
                        InfoTile(label: l10n.confirmLabelFile, value: setup.fileName.isNotEmpty ? setup.fileName : l10n.setupFileUnspecified),
                        InfoTile(label: l10n.confirmLabelPrinter, value: printer?.displayName ?? l10n.setupPrinterUnspecified),
                        _ConfirmCopiesRow(
                          label: l10n.confirmLabelCopies,
                          copies: copies,
                          selectable: _copiesSelectable(setup),
                          availability: (setup.support['copies'] ?? '').trim().toLowerCase(),
                          localeName: l10n.localeName,
                          numeralText: widget.bridge.numeralText,
                          onChanged: (next) {
                            // The same draft key the setup step and the presets
                            // write, and the key submitPrintPlan reads: the
                            // engine's per-copy loop (repeat(copies) in the RAW,
                            // LPD and USB paths, the `copies` attribute on IPP)
                            // is what turns this number into three pages.
                            widget.bridge.updatePrintDraftValue('copies', next);
                            setState(() {});
                          },
                        ),
                        InfoTile(label: l10n.confirmLabelPages, value: _draftValue(draft, 'pageRange', setup.pageRange)),
                        InfoTile(label: l10n.setupColorMode, value: _reportedLabel(setup.colorModes, draft, 'colorMode')),
                        InfoTile(label: l10n.setupOrientation, value: _reportedLabel(setup.orientations, draft, 'orientation')),
                        InfoTile(label: l10n.setupPaperSize, value: _reportedLabel(setup.paperSizes, draft, 'paperSize')),
                        InfoTile(label: l10n.setupDuplex, value: _reportedLabel(setup.duplexModes, draft, 'duplexMode')),
                        if (multiDocumentJob) ...[
                          const SizedBox(height: 8),
                          InfoTile(
                            key: const Key('job-total-pages'),
                            label: pfs(l10n.localeName, 'jobTotalPages'),
                            value: jobTotalPages == null
                                ? pfs(l10n.localeName, 'jobPagesUnknown')
                                : '${widget.bridge.numeralText('$jobTotalPages')} '
                                    '${pfs(l10n.localeName, 'jobPagesSuffix')}',
                          ),
                        ],
                        const SizedBox(height: 8),
                        // Estimated sheets — honest arithmetic, labeled as an
                        // estimate, unknown when the core reported nothing.
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(14),
                          decoration: BoxDecoration(
                            color: TolbaColors.primary.withValues(alpha: 0.07),
                            borderRadius: BorderRadius.circular(TolbaRadius.md),
                          ),
                          child: shownSheets == null
                              ? Row(
                                  children: [
                                    const Icon(Icons.help_outline_rounded,
                                        size: 18, color: TolbaColors.primary),
                                    const SizedBox(width: 10),
                                    Expanded(
                                      child: Text(
                                        '${pfs(l10n.localeName, 'confirmEstimatedSheets')}: ${pfs(l10n.localeName, 'confirmSheetsUnknown')}',
                                        style: const TextStyle(
                                            fontWeight: FontWeight.w700, fontSize: 13),
                                      ),
                                    ),
                                  ],
                                )
                              : Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Row(
                                      children: [
                                        const Icon(Icons.layers_rounded,
                                            size: 18, color: TolbaColors.primary),
                                        const SizedBox(width: 10),
                                        Expanded(
                                          child: Text(
                                            '${pfs(l10n.localeName, 'confirmEstimatedSheets')}:',
                                            style: const TextStyle(
                                                fontWeight: FontWeight.w700, fontSize: 13),
                                          ),
                                        ),
                                        Text(
                                          widget.bridge.numeralText('$shownSheets'),
                                          style: const TextStyle(
                                              fontWeight: FontWeight.w900, fontSize: 22),
                                        ),
                                        const SizedBox(width: 6),
                                        Text(
                                          pfs(l10n.localeName, 'confirmSheetsSuffix'),
                                          style: Theme.of(context).textTheme.bodySmall,
                                        ),
                                      ],
                                    ),
                                    const SizedBox(height: 6),
                                    Text(
                                      pfs(l10n.localeName,
                                          multiDocumentJob ? 'jobEstimateNote' : 'confirmEstimateNote'),
                                      style: Theme.of(context).textTheme.labelSmall,
                                    ),
                                  ],
                                ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 16),
                  // The job (spec 8.48-8.52): the documents it will send, in the order they go out,
                  // and the one option a document can override. Shown for a single document too,
                  // because that is where the second one is added.
                  _buildJobSection(l10n, setup, draft, multiDocumentJob),
                  const SizedBox(height: 16),
                  // Where the selected printer is, before the user confirms (50.29, 50.31).
                  PrinterNoteLine(note: printer?.notes, localeName: l10n.localeName, emphasis: true),
                  // Read-only print plan: printer, tray, why, and what was
                  // ruled out. It never switches anything; using a suggested
                  // printer is an explicit tap.
                  // Row 36.3: the printer's reported state and the engine's
                  // own alternatives, before the plan itself.
                  if (printer != null)
                    PrinterStateAlert(
                      printer: printer,
                      alternatives: (_shownDecision?.eligible ?? const <DecisionCandidate>[])
                          .where((c) => c.printerId.isNotEmpty && c.printerId != printer.id)
                          .toList(),
                      onUsePrinter: (id) {
                        widget.bridge.selectPrinter(id);
                        setState(() {});
                      },
                    ),
                  PrintDecisionPanel(
                    key: ValueKey('decision-${_signature()}'),
                    load: () => _loadDecision(setup, draft),
                    selectedPrinterId: printer?.id ?? '',
                    // The source this job asks for. It is the one the payload carries, so the panel
                    // states it instead of the engine's own reading of the trays, which never
                    // reaches the printer. Automatic (or no draft value) passes empty, and the panel
                    // then says so and labels the engine's reading as a suggestion.
                    requestedTrayId: _draftValue(draft, 'paperSource', 'AUTO'),
                    requestedTrayLabel: _requestedTrayLabel(setup, draft),
                    onUsePrinter: (id) {
                      widget.bridge.selectPrinter(id);
                      setState(() {});
                    },
                    // The state alert above the panel reads the same answer, so a
                    // loaded plan rebuilds the screen once.
                    onLoaded: (d) {
                      if (!mounted) return;
                      setState(() => _shownDecision = d);
                    },
                    showScores: widget.bridge.settings.simpleMode == false,
                  ),
                  if (widget.bridge.settings.simpleMode == false) ...[
                    const SizedBox(height: 16),
                    SectionCard(
                      title: pfs(l10n.localeName, 'setupSectionAdvanced'),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          InfoTile(label: pfs(l10n.localeName, 'setupProtocolLegacy'), value: _reportedText(draft, 'protocol')),
                          InfoTile(label: l10n.setupPaperSource, value: _reportedText(draft, 'paperSource')),
                          InfoTile(label: l10n.setupQuality, value: _reportedLabel(setup.qualities, draft, 'quality')),
                          InfoTile(label: pfs(l10n.localeName, 'setupMediaTypeLegacy'), value: _reportedText(draft, 'mediaType')),
                          InfoTile(label: pfs(l10n.localeName, 'setupScalingLegacy'), value: _scalingText(draft)),
                        ],
                      ),
                    ),
                  ],
                  // Real warnings from the setup payload.
                  for (final warning in setup.warnings) ...[
                    const SizedBox(height: 12),
                    InlineBanner(
                      variant: InlineBannerVariant.warning,
                      message: warning,
                      dense: true,
                    ),
                  ],
                  // Phase 2: say WHY Print is disabled instead of a silent grey button.
                  for (final blocker in PrintReadiness.blockers(hasPrinter: printer != null, setup: setup)) ...[
                    const SizedBox(height: 12),
                    InlineBanner(
                      variant: InlineBannerVariant.warning,
                      message: PrintReadiness.blockerText(blocker, l10n.localeName),
                      dense: true,
                      actionLabel: blocker == ReadinessBlocker.noPrinter
                          ? pfs(l10n.localeName, 'confirmSelectPrinterCta')
                          : (l10n.localeName == 'ar' ? 'تعديل الإعدادات' : 'Edit settings'),
                      onAction: () => widget.setSection(blocker == ReadinessBlocker.noPrinter
                          ? AppSection.discoveryResults
                          : AppSection.printSetup),
                    ),
                  ],
                  // Secure print (IPP only). Hidden entirely when unsupported, and gone once the card
                  // holds a dispatched job: the PIN is cleared on send and is never saved, so what would
                  // be left under a finished job is an empty field and a live eye - controls for a job the
                  // printer already has. Settings that can still be read stay on the screen (the printer
                  // summary above is information); a card whose whole content is a control goes away.
                  if (_flags.securePrintPin &&
                      _cardKind != UndoHoldKind.dispatched) ...[
                    const SizedBox(height: 16),
                    if (securePrintFieldAvailable(
                        flags: _flags, protocol: _draftValue(draft, 'protocol', 'AUTO')))
                      SecurePrintCard(controller: _pinController, enabled: !_submitting)
                    else
                      const SecurePrintNeedsIppNote(),
                  ],
                  // The engine's own answer about the hold belongs to the job, not to the PIN card,
                  // so it stays on the screen when that card goes. The host sends a reason key and this
                  // screen words it, because the host does not know which language the screen speaks.
                  if (_flags.securePrintPin && (_release?.message ?? '').isNotEmpty) ...[
                    const SizedBox(height: 8),
                    Text(
                      releaseText(
                        l10n.localeName,
                        _release!.message,
                        fields: _release!.missing,
                      ),
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ],
                  // Real submit failure — retry-safe, button stays enabled.
                  if ((_submitError ?? '').isNotEmpty) ...[
                    const SizedBox(height: 16),
                    // Under a card the failure shows on the card; a certificate
                    // step still needs its own text here.
                    if (!widget.embedded || _certTrust != PrintTrustStep.notRequired)
                    InlineBanner(
                      // A certificate that is not trusted yet is a required
                      // step, not a failed send: it keeps a warning's weight and
                      // is announced (banner.dart announces warning and critical,
                      // not info), without wearing the error colour.
                      variant: _certTrust == PrintTrustStep.notRequired
                          ? InlineBannerVariant.critical
                          : InlineBannerVariant.warning,
                      message: _submitError!,
                      // Phase 2: printer asked for a password -> jump to its page.
                      actionLabel: PrintReadiness.looksLikeAuthFailure(_submitError!)
                          ? (l10n.localeName == 'ar' ? 'إدخال بيانات الطابعة' : 'Enter printer credentials')
                          : null,
                      onAction: PrintReadiness.looksLikeAuthFailure(_submitError!)
                          ? () => widget.setSection(AppSection.printerDetails)
                          : null,
                    ),
                    // The refusal leads to the exact fingerprint it is about.
                    // Seeded with the status already read, so it cannot render
                    // as an empty box under the sentence.
                    if (_certTrust == PrintTrustStep.showFingerprint) ...[
                      const SizedBox(height: 12),
                      TlsPinCard(
                        key: const ValueKey('confirm-tls-pin-card'),
                        initialStatus: _certStatus,
                        load: () => widget.bridge.getTlsPinStatus(
                            widget.bridge.selectedPrinterId ?? ''),
                        // The fingerprint the card's dialog showed goes with the call: the host
                        // refuses a blank pin, so a dropped value is a button that cannot work.
                        trust: (fingerprint) =>
                            widget.bridge.trustPrinterTlsCertificate(
                                widget.bridge.selectedPrinterId ?? '', fingerprint),
                        clear: () => widget.bridge.clearPrinterTlsPin(
                            widget.bridge.selectedPrinterId ?? ''),
                      ),
                    ],
                  ],
                  // A held job: the window, its countdown and the undo control.
                  if (_cardHoldId != null) ...[
                    const SizedBox(height: 16),
                    UndoHoldCard(
                      key: ValueKey('undo-hold-$_cardHoldId'),
                      load: () => widget.bridge.getUndoHoldState(_cardHoldId!),
                      undo: (id) => widget.bridge.undoPrintHold(id),
                      onInterrupted: (key) async {
                        final heldSetup = _holdSetup;
                        final shownId = _cardHoldId;
                        if (heldSetup == null) return;
                        await _offerInterruptedChoice(heldSetup, _holdPrinterId, knownKey: key);
                        if (!mounted) return;
                        // The decision was made, so the old hold no longer
                        // describes this screen: it is cleared rather than left
                        // behind. A resend inside the choice set its own hold and
                        // is left alone.
                        if (_cardHoldId == shownId) {
                          setState(() {
                            _holdId = null;
                            _cardHoldId = null;
                          });
                        }
                      },
                      onEnded: (kind) async {
                        if (!mounted) return;
                        final endedHold = _holdId ?? _cardHoldId ?? '';
                        // A final state: Print is free again and the window
                        // choice comes back, while the card keeps the final state
                        // on screen. DISPATCHING does not come through here.
                        setState(() {
                          _holdId = null;
                          _cardKind = kind;
                          // A state the app gave up asking about is not a safe
                          // state: the job may still be held, so Print comes back
                          // only behind the "I checked the printer" step.
                          if (kind == UndoHoldKind.other) _needsPrinterAck = true;
                        });
                        await _afterHoldEnded(kind, endedHold);
                      },
                      onUncertain: () {
                        if (!mounted) return;
                        setState(() => _needsPrinterAck = true);
                      },
                      onDismiss: () => setState(() {
                        _cardHoldId = null;
                        _cardKind = null;
                      }),
                      refreshOn: widget.bridge.undoHoldFailure,
                    ),
                  ],
                  // The undo window is a choice; it starts at ten seconds and can be turned off.
                  // A multi-document job has no window: its documents go out one after another, and
                  // holding each of them is not one action the user could undo.
                  if (_holdId == null && multiDocumentJob) ...[
                    const SizedBox(height: 16),
                    Text(
                      pfs(l10n.localeName, 'jobNoHoldNote'),
                      style: Theme.of(context).textTheme.labelSmall,
                    ),
                  ] else if (_holdId == null && _cardHoldId == null) ...[
                    // Not under a card. The chips below are the window for the NEXT send, but sitting
                    // under "The job was sent" or "Confirmed by printer" they read as this job's undo
                    // promise, and there is no undo once the send has left the app. Gate run
                    // 48303275781's confirmed capture had them under a finished job, which is what
                    // "the undo window goes when printing starts" means in practice: the card holds
                    // the result, the setting comes back when the card is dismissed.
                    const SizedBox(height: 16),
                    Text(undoHoldText(l10n.localeName, 'holdWindowLabel'),
                        style: const TextStyle(fontWeight: FontWeight.w700)),
                    const SizedBox(height: 8),
                    // The group carries the label, so a screen reader says what
                    // the chips are for instead of reading three bare numbers.
                    Semantics(
                      container: true,
                      label: undoHoldText(l10n.localeName, 'holdWindowLabel'),
                      child: Wrap(
                        spacing: 8,
                        children: [
                          for (final seconds in const [0, 5, 10])
                            ChoiceChip(
                              key: ValueKey('hold-window-$seconds'),
                              selected: _holdSeconds == seconds,
                              onSelected: _submitting
                                  ? null
                                  : (_) => setState(() => _holdSeconds = seconds),
                              label: Text(seconds == 0
                                  ? undoHoldText(l10n.localeName, 'holdOff')
                                  : undoHoldCountdown(l10n.localeName, seconds)),
                            ),
                        ],
                      ),
                    ),
                  ],
                  // Holds the app lost while it was closed. Taken once at app
                  // level, so a second visit does not repeat it; dismissable,
                  // and it never claims nothing was printed: the app does not
                  // know that, so it sends the user to the queue instead.
                  ValueListenableBuilder<List<Map<String, dynamic>>>(
                    valueListenable: widget.bridge.droppedUndoHolds,
                    builder: (context, dropped, _) {
                      if (dropped.isEmpty) return const SizedBox.shrink();
                      return Padding(
                        padding: const EdgeInsets.only(top: 16),
                        child: InlineBanner(
                          key: const ValueKey('undo-dropped-banner'),
                          variant: InlineBannerVariant.warning,
                          message: undoHoldDropped(l10n.localeName, dropped.length),
                          dense: true,
                          actionLabel: undoHoldText(l10n.localeName, 'dismiss'),
                          onAction: widget.bridge.dismissDroppedUndoHolds,
                        ),
                      );
                    },
                  ),
                  // 38.21: the text-route ask. The engine's route for this file
                  // is TEXT, so the send would print the extracted text and not
                  // the file. Its own sentence comes first, printed verbatim, so
                  // the screen and the job cannot disagree about what is lost;
                  // then the two clauses; then the two answers. Print stays off
                  // until the user takes one of them.
                  // Row 50.89: the host's sentence is shown here whenever there is one, not only
                  // inside the text-ask card below. That card exists for the TEXT route, so a REFUSED
                  // sentence - the send will refuse this file - could not reach this step at all, and
                  // this is the last screen before the send. When the route is TEXT the card prints
                  // the same sentence, so it is not repeated here.
                  if (!_officeTextRoute && _officeNoteLine(l10n).trim().isNotEmpty) ...[
                    const SizedBox(height: 24),
                    GlassCard(
                      key: const ValueKey('office-note-banner'),
                      padding: const EdgeInsets.all(20),
                      child: Text(
                        // 50.85: the same chain as the text-ask card - the key the host named, then the
                        // route it named, then its own sentence. A refusal used to reach this banner as
                        // the host's Arabic on an English screen.
                        // 52.19c: and it reached it in the screen's direction, which reverses an Arabic
                        // sentence for the person reading it. Direction from the sentence, Latin runs
                        // isolated inside it, Text kept as the widget.
                        isolateBidiRuns(_officeNoteLine(l10n)),
                        key: const ValueKey('confirm-office-note'),
                        textDirection: bidiDirectionOf(_officeNoteLine(l10n)),
                        textAlign: TextAlign.start,
                        style: Theme.of(context).textTheme.bodyMedium,
                      ),
                    ),
                  ],
                  if (_officeTextRoute) ...[
                    const SizedBox(height: 24),
                    GlassCard(
                      key: const ValueKey('office-text-ask'),
                      padding: const EdgeInsets.all(20),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          if (_officeNoteLine(l10n).trim().isNotEmpty) ...[
                            Text(
                              // 52.19c: same rule as the refusal banner - the sentence's own direction,
                              // the Latin runs inside it isolated, the widget unchanged.
                              isolateBidiRuns(_officeNoteLine(l10n)),
                              key: const ValueKey('office-text-engine-note'),
                              textDirection: bidiDirectionOf(_officeNoteLine(l10n)),
                              textAlign: TextAlign.start,
                              style: Theme.of(context).textTheme.bodyMedium,
                            ),
                            const SizedBox(height: 12),
                          ],
                          Text(
                            pfs(l10n.localeName, 'officeTextStatement'),
                            key: const ValueKey('office-text-statement'),
                            style: Theme.of(context)
                                .textTheme
                                .titleSmall
                                ?.copyWith(fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 8),
                          Text(
                            pfs(l10n.localeName, 'officeTextBody'),
                            key: const ValueKey('office-text-body'),
                            style: Theme.of(context).textTheme.bodySmall,
                          ),
                          // 38.21: the two answers only where the host still wants
                          // one. A TEXT route its policy already approves still says
                          // what will be lost, and asks nothing.
                          if (_officeTextAsks) ...[
                            const SizedBox(height: 16),
                            Row(
                              children: [
                                Expanded(
                                  child: FilledButton(
                                    key: const ValueKey('office-text-print'),
                                    onPressed: _submitting ? null : _approveOfficeText,
                                    child: Text(pfs(l10n.localeName, 'officeTextPrint')),
                                  ),
                                ),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: OutlinedButton(
                                    key: const ValueKey('office-text-choose-another'),
                                    onPressed:
                                        _submitting ? null : _chooseAnotherFileForOfficeText,
                                    child: Text(pfs(l10n.localeName, 'officeTextChooseAnother')),
                                  ),
                                ),
                              ],
                            ),
                          ],
                        ],
                      ),
                    ),
                  ],
                  const SizedBox(height: 32),
                  if (doorBlocks) ...[
                    InlineBanner(
                      variant: InlineBannerVariant.critical,
                      message: quickPrintDoorRefusalText(l10n.localeName, doorRefusal) ?? '',
                      dense: true,
                    ),
                    const SizedBox(height: 12),
                  ],
                  if (!widget.embedded && _cardKind != UndoHoldKind.dispatched)
                  Row(
                    children: [
                      Expanded(
                        child: OutlinedButton(
                          onPressed:
                              _submitting ? null : () => widget.setSection(AppSection.printSetup),
                          style: OutlinedButton.styleFrom(minimumSize: const Size(0, 56)),
                          child: Text(l10n.confirmEditSettings),
                        ),
                      ),
                      const SizedBox(width: 16),
                      Expanded(
                        flex: 2,
                        child: FilledButton.icon(
                          key: const Key('confirm-submit'),
                          onPressed: canSubmitNow
                              ? (_thermalFileRoute ? _printThermalFile : () => _submitWithAck(setup))
                              : null,
                          style: FilledButton.styleFrom(minimumSize: const Size(0, 56)),
                          icon: _submitting
                              ? const SizedBox(
                                  width: 24,
                                  height: 24,
                                  child: CircularProgressIndicator(color: Colors.white, strokeWidth: 2))
                              : const Icon(Icons.print_rounded),
                          label: Text(
                            // True whether the job goes out or is refused: the
                            // engine talks to the printer before it can answer
                            // either way.
                            _submitting
                                ? pfs(l10n.localeName, 'confirmTalkingToPrinter')
                                : l10n.confirmStartPrint,
                            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 16),
                          ),
                        ),
                      ),
                    ],
                  ),
                  // 44.1/44.2: why the thermal send stopped, said where the button is. A file the
                  // host refused is a sentence, never a silent nothing.
                  if (_thermalRefusal.isNotEmpty)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        _thermalRefusal,
                        key: const ValueKey('thermal-refusal'),
                        textAlign: TextAlign.center,
                      ),
                    ),
                  // 38.21: why Print is off, said where the button is, only
                  // while the question is really the reason it is off.
                  if (!widget.embedded && _officeTextAsks && _officeTextAnswer == null)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        pfs(l10n.localeName, 'officeTextHint'),
                        key: const ValueKey('office-text-hint'),
                        textAlign: TextAlign.center,
                        style: Theme.of(context).textTheme.labelMedium,
                      ),
                    ),
                  // 50.99: the printer answered and said it will not print. The button stays and says why, in the two
                  // sentences the card already uses, so nothing new is written and the two doors speak the same.
                  if (!widget.embedded && gate != null && gate != PrinterPrintGate.allowed)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        gate == PrinterPrintGate.offline ? l10n.pcPrintOffline : l10n.pcPrintNotReady,
                        key: const ValueKey('confirm-print-gate-reason'),
                        textAlign: TextAlign.center,
                        style: Theme.of(context).textTheme.labelMedium,
                      ),
                    ),
                  const SizedBox(height: 40),
                ],
              ),
            ],
          );
        },
      ),
    );
  }
}

/// Row 52.28: the copy count on the confirm step, and the two shapes it has.
///
///  - the printer reported copies as something it can do: a 1..99 stepper whose
///    value is written into the print draft, which the submit sends and the
///    engine's per-copy loop consumes;
///  - it did not (unsupported, or nothing reported at all): NO control. The
///    count that will really print, and one line saying why it cannot be
///    changed here. A stepper on that path would set a number the engine
///    normalises back to one copy - the offered-and-silently-ignored defect this
///    row exists to remove.
class _ConfirmCopiesRow extends StatelessWidget {
  const _ConfirmCopiesRow({
    required this.label,
    required this.copies,
    required this.selectable,
    required this.availability,
    required this.localeName,
    required this.numeralText,
    required this.onChanged,
  });

  final String label;
  final int copies;
  final bool selectable;

  /// The host's own word: `available`, `limited`, `unknown`, `unsupported`, or
  /// empty when the host said nothing at all.
  final String availability;
  final String localeName;
  final String Function(String) numeralText;
  final ValueChanged<int> onChanged;

  bool get _isArabic => localeName == 'ar';

  /// Why the count cannot be set here. Two different reasons, because they are
  /// different facts: the printer said it cannot, or the printer said nothing.
  String get _reason {
    if (availability == 'unsupported') {
      return _isArabic
          ? 'عدد النسخ غير متاح على هذه الطابعة في هذا المسار، لذلك ستُطبع نسخة واحدة.'
          : "Copies aren't available on this printer over this connection, so one copy will print.";
    }
    return _isArabic
        ? 'لم تُبلّغ الطابعة عن دعم عدد النسخ، لذلك ستُطبع نسخة واحدة ولا يمكن ضبط العدد من هنا.'
        : "The printer didn't report whether it can print copies, so one copy will print and the count can't be set here.";
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final muted = theme.colorScheme.onSurfaceVariant;
    final valueStyle = theme.textTheme.bodyMedium?.copyWith(
          fontWeight: FontWeight.w700,
          height: 1.35,
        ) ??
        const TextStyle(fontSize: 14);

    if (!selectable) {
      return Padding(
        padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.xs + 2),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Expanded(
                  child: Text(
                    label,
                    style: theme.textTheme.bodySmall?.copyWith(color: muted),
                  ),
                ),
                Text(
                  numeralText('$copies'),
                  key: const ValueKey('confirm-copies-value'),
                  style: valueStyle,
                ),
              ],
            ),
            const SizedBox(height: 4),
            Text(
              _reason,
              key: const ValueKey('confirm-copies-unavailable'),
              style: theme.textTheme.labelSmall?.copyWith(color: muted, height: 1.35),
            ),
          ],
        ),
      );
    }

    return Padding(
      padding: const EdgeInsets.symmetric(vertical: TolbaSpacing.xs),
      child: Row(
        children: [
          Expanded(child: Text(label, style: valueStyle)),
          IconButton(
            key: const ValueKey('confirm-copies-decrement'),
            tooltip: a11yLabel(context, 'fewer'),
            onPressed: copies > kConfirmCopiesMin ? () => onChanged(copies - 1) : null,
            icon: const Icon(Icons.remove_rounded),
          ),
          // One labelled node with its value, the same contract the setup step's
          // counter carries (50.76).
          Semantics(
            label: label,
            value: numeralText('$copies'),
            excludeSemantics: true,
            child: Text(
              numeralText('$copies'),
              key: const ValueKey('confirm-copies-value'),
              style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 20),
            ),
          ),
          IconButton(
            key: const ValueKey('confirm-copies-increment'),
            tooltip: a11yLabel(context, 'more'),
            onPressed: copies < kConfirmCopiesMax ? () => onChanged(copies + 1) : null,
            icon: const Icon(Icons.add_rounded),
          ),
        ],
      ),
    );
  }
}

/// One document in the job (spec 8.48-8.52): its place in the order, its name, the two controls that
/// move it, the one that removes it, and the copy count only this document prints with.
///
/// A control that is not offered is absent rather than disabled-with-no-reason: the first document
/// has nothing above it, the last nothing below it, and a host that cannot hold the job's own options
/// has no per-document count to change.
class _JobDocumentRow extends StatelessWidget {
  const _JobDocumentRow({
    required this.index,
    required this.name,
    required this.copies,
    required this.copiesEditable,
    required this.pages,
    required this.pagesKnown,
    required this.localeName,
    required this.numeralText,
    this.pageRange = '',
    this.onMoveUp,
    this.onMoveDown,
    this.onRemove,
    this.onCopiesChanged,
    this.onEditPageRange,
  });

  final int index;
  final String name;
  final int copies;
  final bool copiesEditable;
  /// The page count the core reported for this document; 0 when it reported none.
  final int pages;
  final bool pagesKnown;
  /// This document's own page range, and the control that changes it. Both are absent when the host
  /// does not carry a per-document range, so nothing here can be set and then silently ignored.
  final String pageRange;
  final String localeName;
  final String Function(String) numeralText;
  final VoidCallback? onMoveUp;
  final VoidCallback? onMoveDown;
  final VoidCallback? onRemove;
  final void Function(int copies)? onCopiesChanged;
  final VoidCallback? onEditPageRange;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final muted = theme.colorScheme.onSurfaceVariant;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: theme.colorScheme.outline.withValues(alpha: 0.25)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 24,
                height: 24,
                alignment: Alignment.center,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: TolbaColors.primary.withValues(alpha: 0.12),
                ),
                child: Text(
                  numeralText('${index + 1}'),
                  style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w800),
                ),
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  name,
                  key: ValueKey('job-doc-$index-name'),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 13),
                ),
              ),
              if (onMoveUp != null)
                IconButton(
                  key: ValueKey('job-doc-$index-up'),
                  tooltip: pfs(localeName, 'jobMoveUp'),
                  visualDensity: VisualDensity.compact,
                  onPressed: onMoveUp,
                  icon: const Icon(Icons.arrow_upward_rounded, size: 18),
                ),
              if (onMoveDown != null)
                IconButton(
                  key: ValueKey('job-doc-$index-down'),
                  tooltip: pfs(localeName, 'jobMoveDown'),
                  visualDensity: VisualDensity.compact,
                  onPressed: onMoveDown,
                  icon: const Icon(Icons.arrow_downward_rounded, size: 18),
                ),
              if (onRemove != null)
                IconButton(
                  key: ValueKey('job-doc-$index-remove'),
                  tooltip: pfs(localeName, 'jobRemoveDocument'),
                  visualDensity: VisualDensity.compact,
                  onPressed: onRemove,
                  icon: const Icon(Icons.close_rounded, size: 18),
                ),
            ],
          ),
          const SizedBox(height: 2),
          Row(
            children: [
              Expanded(
                child: Text(
                  // 8.51: what this document contributes to the job's total, or that the core never
                  // counted it. Never 0 pages for a document whose count is unknown.
                  pagesKnown
                      ? '${numeralText('$pages')} ${pfs(localeName, 'jobPagesSuffix')}'
                      : pfs(localeName, 'jobPagesUnknown'),
                  key: ValueKey('job-doc-$index-pages'),
                  style: theme.textTheme.bodySmall?.copyWith(color: muted),
                ),
              ),
              Text(
                pfs(localeName, 'jobDocumentCopies'),
                style: theme.textTheme.bodySmall?.copyWith(color: muted),
              ),
              const SizedBox(width: 4),
              if (copiesEditable)
                IconButton(
                  key: ValueKey('job-doc-$index-copies-decrement'),
                  tooltip: a11yLabel(context, 'fewer'),
                  visualDensity: VisualDensity.compact,
                  onPressed: copies > kConfirmCopiesMin
                      ? () => onCopiesChanged?.call(copies - 1)
                      : null,
                  icon: const Icon(Icons.remove_rounded, size: 18),
                ),
              Semantics(
                label: pfs(localeName, 'jobDocumentCopies'),
                value: numeralText('$copies'),
                excludeSemantics: true,
                child: Text(
                  numeralText('$copies'),
                  key: ValueKey('job-doc-$index-copies'),
                  style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 16),
                ),
              ),
              if (copiesEditable)
                IconButton(
                  key: ValueKey('job-doc-$index-copies-increment'),
                  tooltip: a11yLabel(context, 'more'),
                  visualDensity: VisualDensity.compact,
                  onPressed: copies < kConfirmCopiesMax
                      ? () => onCopiesChanged?.call(copies + 1)
                      : null,
                  icon: const Icon(Icons.add_rounded, size: 18),
                ),
            ],
          ),
          if (onEditPageRange != null) ...[
            const SizedBox(height: 2),
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: TextButton.icon(
                key: ValueKey('job-doc-$index-range'),
                onPressed: onEditPageRange,
                style: TextButton.styleFrom(
                  visualDensity: VisualDensity.compact,
                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                  minimumSize: const Size(0, 32),
                ),
                icon: const Icon(Icons.pages_rounded, size: 16),
                label: Text(
                  '${pfs(localeName, 'jobPageRange')}: '
                  '${pageRange.isEmpty || pageRange.toLowerCase() == 'all' ? pfs(localeName, 'jobPageRangeAll') : pageRange}',
                  style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}
