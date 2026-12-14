import 'seed_draft.dart';
import '../models/quick_print.dart';
import '../widgets/a11y_labels.dart';
import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/margin_policy.dart';
import '../models/refusal_vocabulary.dart';
import '../models/setup_validation.dart';
import '../models/print_preflight.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/banner.dart';
import '../widgets/loading_pane.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/section_card.dart';
import '../widgets/print_request_field.dart';
import '../widgets/suggestion_line.dart';
import '../models/capability_summary.dart';
import '../widgets/capability_summary_card.dart';
import 'capabilities_screen.dart';
import 'print_flow_shared.dart';
import 'print_presets.dart';
import '../widgets/print_options_guide_sheet.dart';
import '../widgets/quick_print_door_line.dart';
import '../widgets/printer_status_sheet.dart';
import 'brain_strings.dart';
import 'saved_presets_bar.dart';
import '../widgets/print_presets_panel.dart';
import '../widgets/professional_options_block.dart';
import '../widgets/bidi_text.dart';
import '../widgets/margin_field.dart';
import '../widgets/colour_notice_banner.dart';
import '../widgets/doc_facts_line.dart';
import '../widgets/field_label.dart';

/// Step 3 of the print journey: configure the job.
///
/// Options come strictly from `PrintSetupVm` (the core's real capability
/// payload): supported options are enabled, unsupported ones are shown
/// disabled with a reason, unknown-support ones stay enabled but marked.
/// `canSubmit` from the payload gates the continue button.
///
/// The `currentPrintSetup()` future is MEMOIZED per (printer, preview
/// document) signature — rebuilds reuse the cached future instead of spamming
/// the channel; refreshes are explicit (draft page-range changes, pull
/// refresh button).
/// 34.26.b: the output order a draft carries, kept only when this printer still advertises it.
///
/// The selection the sheet shows is `_outputOrder == option.id` over the advertised options, so the guard has to be
/// here: a draft naming an order the printer no longer offers would otherwise sit in the field, unselected and
/// unsendable, and the sheet would look like a choice had been made. Empty means the sheet shows nothing selected
/// and the job is sent no page-delivery attribute at all.
String outputOrderFromDraft(String? draftValue, List<OptionItemVm> advertised) {
  final token = (draftValue ?? '').trim();
  if (token.isEmpty) return '';
  return advertised.any((option) => option.id == token) ? token : '';
}

class PrintSetupScreen extends StatefulWidget {
  const PrintSetupScreen({
    super.key,
    required this.bridge,
    required this.setSection,
    this.finishedPrints,
  });

  final TolbaBridge bridge;
  final void Function(AppSection) setSection;

  /// 50.4: finished prints with their settings. Null until the host keeps
  /// them; then the setup starts from the last SUCCESSFUL print of the same
  /// kind of document on the same printer instead of the host defaults.
  final List<FinishedPrint> Function()? finishedPrints;

  @override
  State<PrintSetupScreen> createState() => _PrintSetupScreenState();
}

class _PrintSetupScreenState extends State<PrintSetupScreen> {
  // Memoized setup future: one channel call per document/printer state.
  Future<PrintSetupVm>? _setupFuture;
  String _setupSignature = '';

  /// Re-entrancy guard so a slow refresh button cannot stack channel calls.
  bool _refreshInFlight = false;

  /// Re-entrancy guard for the page-range apply (✓ suffix button).
  bool _selectionBusy = false;

  /// Last page-range string applied to the controller — a rebuild (bridge
  /// tick) must never clobber text the user is currently typing.
  String _appliedRange = '';

  /// Why the last confirm was refused, held on screen next to Confirm until the settings that
  /// caused it change. A refusal that disappears with a SnackBar cannot be read - by a person or by
  /// anything watching the screen - which is what gate run 48209415241 ran into.
  String? _refusal;
  String _refusalDraft = '';

  /// The draft as one string, so a refusal is tied to the settings it was about and released the
  /// moment any of them changes.
  String _draftSignature() {
    final draft = widget.bridge.printDraft;
    final keys = draft.keys.toList()..sort();
    return keys.map((k) => '$k=${draft[k]}').join('|');
  }

  /// Real failure of the last page-range apply (surfaced inline).
  String? _rangeError;

  /// Phase 2: preset currently applied (cleared on any manual change) and an
  /// epoch that rebuilds the dropdowns so they show the preset's values.
  PrintPreset? _activePreset;
  int _presetEpoch = 0;

  int _copies = 1;
  // Row 7.3: pages per sheet has no option list of its own. Null means nothing set it (no preset, no
  // draft), and the host is asked about it only then.
  int? _pagesPerSheet;
  /// 6.27: the collation answer for this job. A real setting with a real default, not a value that is
  /// validated and dropped: collated is what a person means by "two copies", and it is what the
  /// transports that send each copy as its own job already produce. On IPP it travels as
  /// multiple-document-handling when the printer reported the collated keyword, and when it did not the
  /// screen says so below instead of leaving the person to find out at the printer.
  bool _collate = true;

  /// The capability summary is folded behind its row until someone opens it.
  bool _capabilitiesOpen = false;
  /// 34.26.b: the output order the person picked, in the printer's own keyword, or '' when nobody picked one.
  /// Empty is not "standard": it means the app sends no page-delivery attribute and the printer prints in the
  /// order the file has, which is what it would have done before this control existed.
  String _outputOrder = '';
  // Empty means "this printer did not report it". These fields must never
  // hold a default: absence is shown as not reported and is omitted from the
  // payload, never replaced with A4 / NORMAL / AUTO.
  String _orientation = '';
  String _paperSize = '';
  String _paperSource = '';
  String _quality = '';
  String _colorMode = '';
  String _duplexMode = '';
  String _protocol = '';
  String _scalingMode = '';
  /// 34.11: the finishing the person chose, in the app's own vocabulary. Empty is nobody chose.
  String _finishing = '';
  String _mediaType = '';
  // Spec 34.26: the margin the user asked for, null when they asked for none. Never defaulted to 0:
  // an empty margin and a requested zero are different requests, and only the user can make the second.
  int? _marginMm;
  final TextEditingController _pageRangeController = TextEditingController();

  @override
  void initState() {
    super.initState();
    // One numeral format everywhere: the copies counter is the number a person actually turns up and
    // down on this screen, so it follows the saved choice like every other count in the app instead
    // of being the one place that always prints Western digits.
    widget.bridge.numerals.addListener(_onNumeralsChanged);
  }

  void _onNumeralsChanged() {
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    widget.bridge.numerals.removeListener(_onNumeralsChanged);
    _pageRangeController.dispose();
    super.dispose();
  }

  /// The copies counter, in the app's saved numeral style. One is the number that stands for
  /// "this printer cannot change copies", so it goes through the same style as any other count.
  String _copiesText(Map<String, String> support) =>
      widget.bridge.numeralText('${_isAvailable(support['copies']) ? _copies : 1}');

  /// Stable identity of the setup state this screen needs. Rebuilds with the
  /// same signature reuse the memoized future — no channel spam, no spinner
  /// flicker.
  String _signature() {
    final preview = widget.bridge.preview;
    final printerId = widget.bridge.selectedPrinterId ?? '';
    return '$printerId|${preview.fileName}|${preview.mimeType}|${preview.totalPages}|${preview.pageRange}';
  }

  Future<PrintSetupVm> _ensureSetupFuture() {
    final signature = _signature();
    if (_setupFuture == null || signature != _setupSignature) {
      _setupSignature = signature;
      // Watchdog: a wedged channel call must surface as an honest load
      // failure (FutureBuilder error state), never a spinner forever.
      _setupFuture = widget.bridge.currentPrintSetup().timeout(const Duration(seconds: 20));
    }
    return _setupFuture!;
  }

  /// Explicit refresh (draft page-range change or user pull) — drops the
  /// memoized future and re-queries the core once. Re-entrancy guarded so a
  /// wedged host cannot stack refresh channel calls.
  void _refreshSetup() {
    if (_refreshInFlight) return;
    _refreshInFlight = true;
    _setupSignature = _signature();
    final next = widget.bridge.currentPrintSetup().timeout(const Duration(seconds: 20));
    _setupFuture = next;
    setState(() {});
    next.whenComplete(() {
      _refreshInFlight = false;
      if (mounted) setState(() {});
    });
  }

  /// Confirm (✓) on the custom page-range field — a real setPageRange channel
  /// call, re-entrancy guarded, 20s-bounded, with the real failure surfaced
  /// inline instead of a silent no-op.
  Future<void> _applySetupRange() async {
    if (_refreshInFlight || _selectionBusy) return;
    _selectionBusy = true;
    setState(() => _rangeError = null);
    try {
      await widget.bridge
          .setPreviewPageRange(_pageRangeController.text)
          .timeout(const Duration(seconds: 20));
      _pageRangeController.text = widget.bridge.preview.pageRange;
      _appliedRange = widget.bridge.preview.pageRange;
      widget.bridge.updatePrintDraftValue('pageRange', widget.bridge.preview.pageRange);
      // The page selection is part of the setup payload — refresh explicitly,
      // once.
      _refreshSetup();
    } catch (e) {
      if (mounted) setState(() => _rangeError = e.toString());
    } finally {
      _selectionBusy = false;
    }
  }

  /// Phase 2: applies a resolved preset to the local fields and the bridge
  /// draft. Only values the printer supports are in [result.values].
  void _applyPreset(PrintPreset preset, PresetResult result) {
    final locale = AppLocalizations.of(context).localeName;
    setState(() {
      result.values.forEach((key, value) {
        switch (key) {
          case 'quality':
            _quality = value;
            break;
          case 'colorMode':
            _colorMode = value;
            break;
          case 'duplexMode':
            _duplexMode = value;
            break;
        }
        widget.bridge.updatePrintDraftValue(key, value);
      });
      _activePreset = preset;
      _presetEpoch++;
    });
    if (result.skipped.isNotEmpty) {
      final names = result.skipped.map((k) => _presetKeyLabel(k, locale)).join(locale == 'ar' ? '، ' : ', ');
      final text = locale == 'ar'
          ? 'الطابعة لا تدعم: $names. تم تطبيق الباقي.'
          : 'This printer does not offer: $names. The rest was applied.';
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(text)));
    }
  }

  /// Row 7.3: true while the host checks the settings before the confirm step.
  bool _validating = false;

  /// The send is held unless the host checked the settings and said ok. A host that cannot
  /// answer, or a printer it does not know, never counts as valid.
  Future<void> _confirmIfValid(AppLocalizations l10n) async {
    final printerId = widget.bridge.selectedPrinterId ?? '';
    setState(() => _validating = true);
    // Row 7.3: the 15 settings the host validator does not cover are checked
    // here, against the lists this printer reported. A setup payload that never
    // arrived leaves every one of them "not checked", not "valid".
    PrintSetupVm? setup;
    try {
      setup = await _ensureSetupFuture();
    } catch (_) {
      setup = null;
    }
    // One pre-flight, shared with every other way of reaching the confirm step (print_preflight.dart):
    // the same draft check, the same host validator and the same confirmRefusal.
    final refusal = await preflightPrintSettings(
      setup: setup,
      draft: widget.bridge.printDraft,
      copies: _copies,
      pagesPerSheet: _pagesPerSheet,
      // The draft may carry a collation answer. It is checked against the printer like every other
      // draft value, and the screen says in words that the app does not put it on the wire - checking
      // it is not a claim that it travels.
      collate: _collate,
      validateHost: () => widget.bridge.validatePrintSettings(
        printerId,
        copies: _copies,
        pagesPerSheet: _pagesPerSheet,
        collate: _collate,
      ),
    );
    if (!mounted) return;
    setState(() => _validating = false);
    // One rule, in confirmRefusal: only explicit negative evidence refuses. A host answer that
    // checked nothing because the printer reported no limits is a gap, not a refusal - treating it
    // as one is what stopped a healthy printer from being printed to at all.
    if (!refusal.refuses) {
      setState(() {
        _refusal = null;
        _refusalDraft = '';
      });
      widget.setSection(AppSection.printConfirm);
      return;
    }
    // The host sends a key and its values; the sentence is this screen's, in the language on screen. A
    // key with no wording yet reads as a plain sentence, never as the key itself.
    final reasons = refusal.items.isEmpty
        ? refusal.reasons.join('; ')
        : refusalSentences(l10n.localeName, refusal.items);
    // The whole list goes in as one placeholder, and the finished line reads in its own direction.
    final text = reasons.isEmpty
        ? l10n.setupValidationNotChecked
        : '${l10n.setupValidationBlocked} ${isolateValue(reasons)}';
    // The banner beside Confirm is the refusal. It used to be a SnackBar, which is gone before a
    // person can read it and gone before anything watching the screen can see it: gate run
    // 48209415241 tapped Confirm, was refused, and the artifacts could not say why.
    setState(() {
      _refusal = text;
      _refusalDraft = _draftSignature();
    });
  }

  String _docKind = '';

  void _setDocKind(String kind) {
    if (!mounted || kind == _docKind) return;
    setState(() => _docKind = kind);
  }

  /// Fills draft fields from a suggestion (or its undo). Draft only: nothing
  /// is submitted, the user still reviews and continues.
  ///
  /// [setup] is the payload the caller built the suggestion widget with - the
  /// same one it hands to SuggestionLine/PrintRequestField. It is a parameter
  /// and not read from a field because this method has no setup of its own: the
  /// screen only ever holds the future, and the builder owns the resolved one.
  void _applySuggestedValues(PrintSetupVm setup, Map<String, String> values) {
    setState(() {
      values.forEach((key, value) {
        switch (key) {
          case 'paperSize':
            _paperSize = value;
            break;
          case 'colorMode':
            _colorMode = value;
            break;
          case 'duplexMode':
            _duplexMode = value;
            break;
          case 'quality':
            _quality = value;
            break;
          case 'paperSource':
            _paperSource = value;
            break;
          case 'copies':
            final n = int.tryParse(value);
            if (n == null) return;
            // 6.34: the field holds what this printer accepts, not the app's own ceiling. A value
            // outside the reported range is pulled to the nearest end the printer named, so the
            // refusal happens here instead of at send after every other choice was made.
            _copies = clampCopies(n, setup.copiesMin, setup.copiesMax);
            widget.bridge.updatePrintDraftValue(key, _copies);
            return;
          default:
            return;
        }
        widget.bridge.updatePrintDraftValue(key, value);
      });
      _activePreset = null;
      _presetEpoch++;
    });
  }

  /// Applies one of the user's saved presets. Only values this printer's option
  /// lists contain are applied; the rest is skipped and reported.
  void _applySavedPreset(PrintSetupVm setup, Map<String, dynamic> preset) {
    final locale = AppLocalizations.of(context).localeName;
    final skipped = <String>[];
    // Set when a preset asked for collation and the printer cannot do it. Not an error and not a skip:
    // the value is applied like every other setting, and the person is told what will happen to it.
    var collateNotSent = false;
    String? pick(String key, List<OptionItemVm> options) {
      final raw = preset[key]?.toString() ?? '';
      final wanted = key == 'paperSource' ? paperSourceId(raw) : raw;
      if (wanted.isEmpty) return null;
      for (final o in options) {
        if (o.id.toUpperCase() == wanted.toUpperCase()) return o.id;
      }
      skipped.add(key);
      return null;
    }

    setState(() {
      final q = pick('quality', setup.qualities);
      final c = pick('colorMode', setup.colorModes);
      final d = pick('duplexMode', setup.duplexModes);
      final p = pick('paperSize', setup.paperSizes);
      final s = pick('paperSource', setup.inputTrays);
      final o = pick('orientation', setup.orientations);
      final m = pick('mediaType', setup.mediaTypes);
      if (q != null) {
        _quality = q;
        widget.bridge.updatePrintDraftValue('quality', q);
      }
      if (c != null) {
        _colorMode = c;
        widget.bridge.updatePrintDraftValue('colorMode', c);
      }
      if (d != null) {
        _duplexMode = d;
        widget.bridge.updatePrintDraftValue('duplexMode', d);
      }
      if (p != null) {
        _paperSize = p;
        widget.bridge.updatePrintDraftValue('paperSize', p);
      }
      if (s != null) {
        _paperSource = s;
        widget.bridge.updatePrintDraftValue('paperSource', s);
      }
      if (o != null) {
        _orientation = o;
        widget.bridge.updatePrintDraftValue('orientation', o);
      }
      if (m != null) {
        _mediaType = m;
        widget.bridge.updatePrintDraftValue('mediaType', m);
      }
      final copies = (preset['copies'] as num?)?.toInt() ?? 0;
      if (copies > 0) {
        _copies = clampCopies(copies, setup.copiesMin, setup.copiesMax);
        widget.bridge.updatePrintDraftValue('copies', _copies);
      }
      // Row 7.3: a preset carries pages per sheet and collation too, and the
      // host checks those two itself. They are passed on only when the preset
      // names them - never filled in from a default.
      final presetPagesPerSheet = (preset['pagesPerSheet'] as num?)?.toInt();
      if (presetPagesPerSheet != null && presetPagesPerSheet > 0) {
        _pagesPerSheet = presetPagesPerSheet;
        widget.bridge.updatePrintDraftValue('pagesPerSheet', presetPagesPerSheet);
      }
      // 6.27: a preset's collation is applied like every other setting. It is a real value now - it
      // reaches the wire as multiple-document-handling when the printer reported that it can collate -
      // so writing it into the draft is a setting that travels, not one that looks applied and never
      // leaves the phone.
      if (preset['collate'] is bool) {
        _collate = preset['collate'] as bool;
        widget.bridge.updatePrintDraftValue('collate', _collate);
        collateNotSent = !_collate || setup.collationSupported != true;
      }
      _activePreset = null;
      _presetEpoch++;
    });
    var text = skipped.isNotEmpty
        ? (locale == 'ar'
            ? 'الطابعة لا تدعم بعض خيارات هذا الإعداد، تم تطبيق الباقي.'
            : 'This printer does not offer some options of that preset. The rest was applied.')
        : '';
    if (collateNotSent) {
      final collateText = setup.collationSupported == true
          ? (locale == 'ar'
              ? 'الترتيب من الإعداد المحفوظ مُطبق، لكنه مُطفأ لهذا الطلب فلن تُطبع النسخ مرتبة.'
              : 'The preset\'s collation is applied, but it is off for this job, so the copies will not '
                  'come out collated.')
          : (locale == 'ar'
              ? 'هذه الطابعة لم تُعلن أنها ترتّب النسخ، فلن تُطبع النسخ مرتبة. الطلب سيُطبع كما هو.'
              : 'This printer did not report collation, so the copies will not come out collated. The '
                  'job still prints.');
      text = text.isEmpty ? collateText : '$text\n$collateText';
    }
    if (text.isNotEmpty) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(text)));
    }
  }

  /// 34.26.b: the three PWG 5100.1 page-delivery keywords in the screen's language. A keyword this build has
  /// no words for is shown as it came, rather than being hidden or renamed.
  String _outputOrderLabel(String locale, String keyword) {
    final ar = locale == 'ar';
    switch (keyword) {
      case 'standard':
        return ar ? 'كما في الملف' : 'As in the file';
      case 'reverse-order':
        return ar ? 'معكوس: الأخيرة أولًا' : 'Reversed: last page first';
      case 'same-order-reverse':
        return ar ? 'المجموعات معكوسة، وكل مجموعة بترتيبها' : 'Sets reversed, each set in order';
    }
    return keyword;
  }

  String _presetKeyLabel(String key, String locale) {
    final ar = locale == 'ar';
    switch (key) {
      case 'quality':
        return ar ? 'الجودة' : 'quality';
      case 'colorMode':
        return ar ? 'اللون' : 'color';
      case 'duplexMode':
        return ar ? 'الوجهين' : 'two-sided';
    }
    return key;
  }

  bool _isAvailable(String? state) => state == 'available' || state == 'limited';

  void _toggleCapabilities() {
    setState(() => _capabilitiesOpen = !_capabilitiesOpen);
  }

  /// 6.20: the draft stores the picker's value as the engine's own keyword ("fit", "actual"); an
  /// older draft may hold the display word it was shown ("Fit", "Actual size"). Map both onto the
  /// keyword so the picker's values are the keywords and nothing else has to know the difference.
  String _scalingKeyword(String raw) {
    switch (raw.trim().toLowerCase()) {
      case 'fit':
      case 'fit to page':
      case 'auto':
        return 'fit';
      case 'actual':
      case 'actual size':
      case 'none':
        return 'actual';
      default:
        return '';
    }
  }

  /// 6.20: a stored choice the printer still reports is kept. A printer that reported exactly one
  /// mode is the only case where the screen can pick for the user without guessing - there is one
  /// answer. Two or more is the user's call, so nothing is seeded: the picker shows no selection
  /// and the job sends no print-scaling attribute, which is the printer's own decision. Nothing
  /// here depends on which mode comes first in the list.
  String _scalingResolved(String wanted, List<String> reported) {
    if (wanted.isNotEmpty && reported.contains(wanted)) return wanted;
    return reported.length == 1 ? reported.first : '';
  }

  String _scalingLabel(String locale, String mode) {
    final ar = locale == 'ar';
    switch (mode) {
      case 'fit':
        return ar ? 'ملاءمة (الصفحة كاملة)' : 'Fit (whole page)';
      case 'actual':
        return ar ? 'الحجم الفعلي' : 'Actual size';
      default:
        return mode;
    }
  }

  /// The reported value for one option, or '' when the printer reported none.
  /// An empty option list means "not reported", never "use a default".
  String _defaultOrFirst(String? preferred, List<OptionItemVm> options) {
    // 7.6: a draft value is the value the job will carry, whether or not this
    // payload still lists it. Substituting the first reported option here is
    // what made the screen show one value and send another; the picker below
    // renders an unlisted value as its own entry instead.
    if (preferred != null && preferred.isNotEmpty) return preferred;
    if (options.isNotEmpty) return options.first.id;
    return '';
  }

  /// Paper size and source are never chosen on the user's behalf. The draft
  /// value when the printer still reports it, else the printer's own
  /// "let the printer decide" entry, else nothing: the payload then omits the
  /// attribute and the printer decides. The first reported value is never a
  /// substitute for a pick the user did not make.
  String _defaultOrPrinterChoice(
      String? preferred, List<OptionItemVm> options, String printerChoice) {
    // 7.6: the same rule as _defaultOrFirst. A draft value that is not in this
    // payload is still the value that will be sent, so it stays on screen; the
    // printer's own "decide" entry is only for a draft that names nothing.
    if (preferred != null && preferred.isNotEmpty) {
      return preferred;
    }
    for (final o in options) {
      if (o.id.toUpperCase() == printerChoice) return o.id;
    }
    return '';
  }

  /// 50.4: only options this printer lists right now are taken over.
  /// A provider (when given) answers at once; otherwise the host is asked for
  /// the last confirmed print of this file type on this printer, and the answer
  /// is applied only to values the user has not touched since.
  void _seedFromLastSuccess(PrintSetupVm setup) {
    final printerId = widget.bridge.selectedPrinterId;
    if (printerId == null) return;
    final name = setup.fileName.toLowerCase();
    final dot = name.lastIndexOf('.');
    final kind = dot < 0 ? '' : name.substring(dot + 1);
    if (kind.isEmpty) return;
    final provider = widget.finishedPrints;
    if (provider != null) {
      final last = pickRepeatSettings(provider(), printerId: printerId, docKind: kind);
      seedFromLastSuccess(last, seedAllowedOptions(setup))
          .forEach(widget.bridge.updatePrintDraftValue);
      return;
    }
    seedDraftFromHost(widget.bridge, setup, stillValid: () => mounted).then((changed) {
      if (changed && mounted) setState(() => _syncDraft(setup));
    });
  }

  /// Re-applies the bridge draft to local fields, clamped to the option
  /// lists of THIS setup payload. Safe to run again when a refreshed setup
  /// arrives (initializePrintDraft no-ops once a draft exists).
  void _syncDraft(PrintSetupVm setup) {
    final freshDraft = widget.bridge.printDraft.isEmpty;
    widget.bridge.initializePrintDraft(setup);
    if (freshDraft) _seedFromLastSuccess(setup);
    final draft = widget.bridge.printDraft;

    _copies = printCopiesForDraft(setup, draft);
    // 6.19: a draft value the payload lists is kept. A draft value the payload does NOT list is
    // dropped only when the printer actually advertised a list - then the job would otherwise carry
    // a sheet count this printer never offered. An empty list is the printer saying nothing, and
    // silence is not a refusal: the value the user or the host set stands, and the printer is the
    // one that gets to refuse it.
    _pagesPerSheet = pagesPerSheetForDraft(setup, draft);
    if (_pagesPerSheet == null && (draft['pagesPerSheet'] as num?) != null) {
      widget.bridge.updatePrintDraftValue('pagesPerSheet', null);
    }
    // 6.27: the draft's collation answer, or collated when nothing has set one yet. It is validated with
    // the rest and it is put on the wire as multiple-document-handling when the printer reported that it
    // can collate; when it cannot, the screen says so before the person sends.
    _collate = collateForDraft(draft);
    // 34.26.b: the draft's choice, kept only while this printer still advertises it. The chip list is rebuilt
    // from the advertised keywords on every setup load, so a draft naming an order the printer no longer offers
    // leaves the sheet with nothing selected and the draft cleared - the sheet never shows a selection it cannot
    // honour, and the job is never sent an order the printer did not advertise.
    _outputOrder = outputOrderFromDraft(draft['outputOrder']?.toString(), setup.pageDeliveryOptions);
    if (_outputOrder.isEmpty && (draft['outputOrder']?.toString() ?? '').trim().isNotEmpty) {
      widget.bridge.updatePrintDraftValue('outputOrder', '');
    }
    _orientation = _defaultOrFirst(draft['orientation']?.toString(), setup.orientations);
    _paperSize =
        _defaultOrPrinterChoice(draft['paperSize']?.toString(), setup.paperSizes, 'UNKNOWN');
    _paperSource = _defaultOrPrinterChoice(
        paperSourceId(draft['paperSource']?.toString() ?? ''), setup.inputTrays, 'AUTO');
    _quality = _defaultOrFirst(draft['quality']?.toString(), setup.qualities);
    _colorMode = _defaultOrFirst(draft['colorMode']?.toString(), setup.colorModes);
    _duplexMode = _defaultOrFirst(draft['duplexMode']?.toString(), setup.duplexModes);
    _protocol = _defaultOrFirst(draft['protocol']?.toString(), setup.protocolOptions);
    _mediaType = _defaultOrFirst(draft['mediaType']?.toString(), setup.mediaTypes);
    _marginMm = draftMarginMm(draft);
    // 6.20: the picker's values are the printer's own keywords, so a stored display word from an
    // older draft is mapped onto one. Only an unambiguous printer (exactly one reported mode) is
    // seeded; with two or more the screen shows no selection rather than showing the alphabetically
    // first mode, because showing "actual" while the job sends nothing would crop a document the
    // user never chose to crop.
    _scalingMode =
        _scalingResolved(_scalingKeyword(draft['scalingMode']?.toString() ?? ''), setup.scalingModes);
    // 34.11: the finishing the draft already holds. The printer's reported list decides what is
    // offered; a name it did not report is kept as it stands rather than dropped, so a choice made
    // against an older report is still shown as the choice it was.
    _finishing = (draft['finishing']?.toString() ?? '').trim();
    // Only overwrite the field when the core's range actually changed — a
    // rebuild (bridge tick) mid-edit must never clobber what the user typed.
    if (setup.pageRange != _appliedRange) {
      _appliedRange = setup.pageRange;
      _pageRangeController.text = setup.pageRange;
    }
  }

  /// The scaling control (rows 6.20, 8.12, 8.21). Three answers from the printer, three readings:
  /// - the printer reported modes and the state is available or limited: a picker of exactly those modes;
  /// - the printer reported modes but the state is neither available nor unsupported (unknown): the same
  ///   picker, marked as a request the app cannot confirm, so nothing is presented as a printer fact;
  /// - the printer reported no modes, or says it does not support scaling: no picker, a read-only line with
  ///   the reason ("not reported" or "not supported"), and nothing is sent.
  /// No mode is hard-coded here, "fill" included: whatever the host lists is offered.
  Widget _scalingField(AppLocalizations l10n, PrintSetupVm setup, String? supportState) {
    final modes = setup.scalingModes;
    final unsupported = supportState == 'unsupported';
    final label = pfs(l10n.localeName, 'setupScalingLegacy');
    if (unsupported || modes.isEmpty) {
      return Padding(
        key: const ValueKey('setup-option-scaling-readonly'),
        padding: const EdgeInsets.only(bottom: 16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label, style: const TextStyle(fontWeight: FontWeight.bold)),
            const SizedBox(height: 4),
            _SupportMark(
              label: pfs(l10n.localeName, unsupported ? 'setupOptionUnsupported' : 'setupValueNotReported'),
              warn: unsupported,
            ),
          ],
        ),
      );
    }
    final confirmed = _isAvailable(supportState);
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          DropdownButtonFormField<String>(
            key: const ValueKey('setup-option-scaling'),
            isExpanded: true,
            // No selection when the user has not chosen and the printer
            // reported more than one mode: the hint says who decides.
            initialValue: setup.scalingModes.contains(_scalingMode)
                ? _scalingMode
                : null,
            hint: Text(pfs(l10n.localeName, 'setupPrinterDefault')),
            decoration: InputDecoration(
              label: fieldLabel(pfs(l10n.localeName, 'setupScalingLegacy')),
            ),
            items: [
              for (final mode in setup.scalingModes)
                DropdownMenuItem(
                  value: mode,
                  child: Text(_scalingLabel(l10n.localeName, mode)),
                ),
            ],
            onChanged: (v) {
              if (v == null) return;
              setState(() => _scalingMode = v);
              widget.bridge.updatePrintDraftValue('scalingMode', v);
            },
          ),
          if (!confirmed) ...[
            const SizedBox(height: 4),
            KeyedSubtree(
              key: const ValueKey('setup-option-scaling-unconfirmed'),
              child: _SupportMark(label: pfs(l10n.localeName, 'setupOptionRequestHint'), warn: false),
            ),
          ],
        ],
      ),
    );
  }

  /// The finishing control (34.11), in the basic settings card beside the other capability
  /// controls. It is not behind the advanced mode: see the note where it is called.
  ///
  /// Two answers from the printer, two readings:
  /// - it reported finishings: a picker of exactly those, plus "بدون" first so a choice can be taken
  ///   back. No finishing is hard-coded: whatever the host lists is offered.
  /// - it reported none: no picker, a read-only line saying so, and nothing is sent. A hidden control
  ///   would read as "this app has no finishing", which is not what the printer said.
  Widget _finishingField(AppLocalizations l10n, PrintSetupVm setup) {
    final options = setup.finishings;
    final label = pfs(l10n.localeName, 'setupFinishing');
    if (options.isEmpty) {
      return Padding(
        key: const ValueKey('setup-option-finishing-readonly'),
        padding: const EdgeInsets.only(bottom: 16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label, style: const TextStyle(fontWeight: FontWeight.bold)),
            const SizedBox(height: 4),
            _SupportMark(label: pfs(l10n.localeName, 'setupValueNotReported'), warn: false),
          ],
        ),
      );
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          DropdownButtonFormField<String>(
            // The key carries the payload signature and the preset epoch, like every other option
            // field here: a refreshed setup (new lists, or a value the printer no longer reports)
            // and an applied preset both rebuild the field with a fresh selection. A const key would
            // leave the old selection showing, which is the quiet way a copied control goes wrong.
            key: ValueKey('setup-option-finishing-$_setupSignature-$_presetEpoch'),
            isExpanded: true,
            initialValue: _finishing,
            decoration: InputDecoration(label: fieldLabel(label)),
            items: [
              DropdownMenuItem(
                value: '',
                child: Text(pfs(l10n.localeName, 'setupFinishingNone')),
              ),
              for (final option in options)
                DropdownMenuItem(
                  value: option.id,
                  child: Text(option.label),
                ),
              // A choice made against an older report is still the choice it was: it stays in the
              // control as its own name rather than vanishing from the screen that set it.
              if (_finishing.isNotEmpty && !options.any((o) => o.id == _finishing))
                DropdownMenuItem(
                  value: _finishing,
                  child: Text(_finishing),
                ),
            ],
            onChanged: (v) {
              if (v == null) return;
              setState(() => _finishing = v);
              widget.bridge.updatePrintDraftValue('finishing', v);
            },
          ),
        ],
      ),
    );
  }

  Widget _optionDropdown({
    required String label,
    required String optionKey,
    required List<OptionItemVm> options,
    required String value,
    required String? supportState,
    required void Function(String) onChange,
    String? sentinelId,
    String? sentinelLabelKey,
  }) {
    final l10n = AppLocalizations.of(context);
    // The host's own "let the printer decide" entry arrives with one label
    // for every locale. Translate that one entry here so an English UI does
    // not show an Arabic sentence; every other label is the host's own text.
    final sentinel = sentinelId?.toUpperCase();
    String labelFor(OptionItemVm e) =>
        sentinel != null && e.id.toUpperCase() == sentinel && sentinelLabelKey != null
            ? pfs(l10n.localeName, sentinelLabelKey)
            : e.label;
    final unsupported = supportState == 'unsupported';
    final unavailable = options.isEmpty;
    final unknown = !unsupported && !unavailable && !_isAvailable(supportState);
    // An empty list means "nothing was reported" unless the host says the
    // option is unsupported. Those two read differently to the user and must
    // not share one badge.
    final notReported = unavailable && !unsupported && !_isAvailable(supportState);
    final enabled = !unsupported && !unavailable;
    // 7.6: what is on screen is what the job sends. A value this payload does
    // not list is shown as its own entry and marked as the host's value, never
    // swapped for the first option the printer happens to report.
    final listed = options.any((e) => e.id == value);
    final current =
        value.isNotEmpty ? value : (options.isNotEmpty ? options.first.id : '');
    final hostValueUnlisted = enabled && value.isNotEmpty && !listed;
    // The host's own "let the printer decide" entry says everything a badge
    // would; adding one on top would repeat it.
    final printerDefault = current.toUpperCase() == 'UNKNOWN';

    Widget? badge;
    if (unsupported) {
      badge = _SupportMark(label: pfs(l10n.localeName, 'setupOptionUnsupported'), warn: true);
    } else if (notReported) {
      badge = _SupportMark(label: pfs(l10n.localeName, 'setupValueNotReported'), warn: false);
    } else if (unavailable) {
      badge = _SupportMark(label: pfs(l10n.localeName, 'setupOptionUnavailable'), warn: false);
    } else if (unknown && !printerDefault) {
      // A state the app cannot confirm is a request the user is making, not a
      // value the printer reported: the badge says so instead of "unknown".
      badge = _SupportMark(label: pfs(l10n.localeName, 'setupOptionRequestHint'), warn: false);
    } else if (hostValueUnlisted) {
      // 7.6: this value is the host's own and it will be sent, but this
      // printer's list does not carry it. Say that, rather than showing a
      // different option as though it were the one chosen.
      badge = _SupportMark(label: pfs(l10n.localeName, 'setupValueNotReported'), warn: false);
    }

    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // 7.2: a picker lists what the printer supports and nothing else. An option the
          // printer does not support, or reported nothing for, is a read-only line with
          // its reason below instead of a disabled item that still reads as a choice.
          if (!enabled)
            Padding(
              key: ValueKey('setup-option-$optionKey-readonly'),
              padding: const EdgeInsets.symmetric(vertical: 4),
              child: Text(label, style: const TextStyle(fontWeight: FontWeight.bold)),
            )
          else
          DropdownButtonFormField<String>(
            // The key carries the payload signature so a refreshed setup
            // (new option lists / clamped value) rebuilds the field fresh.
            key: ValueKey('setup-option-$optionKey-$_setupSignature-$_presetEpoch'),
            initialValue: current.isEmpty ? null : current,
            // isExpanded: the field takes the row width, so a long option label wraps/clips inside it.
            isExpanded: true,
            decoration: InputDecoration(
              label: fieldLabel(label, style: const TextStyle(fontWeight: FontWeight.bold)),
            ),
            items: [
              // 7.6: the host's value is its own entry when the list omits it,
              // so the field can show it without inventing a label for it.
              if (hostValueUnlisted)
                DropdownMenuItem<String>(
                  value: value,
                  child: BidiText(labelFor(OptionItemVm(id: value, label: value))),
                ),
              ...options.map(
                  (e) => DropdownMenuItem<String>(value: e.id, child: BidiText(labelFor(e)))),
            ],
            // Unsupported options stay visible but disabled, with the reason
            // from the support map rendered next to them.
            onChanged: enabled
                ? (next) {
                    if (next == null) return;
                    setState(() {
                      _activePreset = null;
                      onChange(next);
                    });
                  }
                : null,
          ),
          if (badge != null) ...[badge, const SizedBox(height: 4)],
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final selectedPrinter = widget.bridge.printerById(widget.bridge.selectedPrinterId ?? '');

    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: FutureBuilder<PrintSetupVm>(
            future: _ensureSetupFuture(),
            builder: (context, snapshot) {
              if (snapshot.connectionState == ConnectionState.waiting) {
                return const LoadingPane(
                  arLabel: 'جارٍ قراءة خيارات الطابعة…',
                  enLabel: 'Reading the printer options…',
                );
              }
              final setup = snapshot.data;
              if (setup == null) {
                return Center(child: Text(l10n.setupLoadFailed));
              }

              _syncDraft(setup);
              final refusal =
                  (_refusal != null && _refusalDraft == _draftSignature()) ? _refusal : null;
              final support = setup.support;
              // The step this page is, from the flow's own list rather than a literal: the pill and
              // the spoken anchor both read it.
              final stepIndex = PrintFlowStep.values.indexOf(PrintFlowStep.setup) + 1;
              final stepTotal = PrintFlowStep.values.length;
              final pageRangeEnabled =
                  _isAvailable(support['pageRange']) && setup.supportsPageSelection;

              // The forward action leads: the confirm row is pinned above the tab bar and the
              // settings scroll under it. Left as the last child of the list, the control sat below
              // the fold on first open - the settings list is taller than the viewport on a
              // 1080x1920 screen - and run 48202548127 never got it on screen at all.
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Expanded(
                    child: ListView(
                      padding: const EdgeInsets.fromLTRB(24, 16, 24, 24),
                      children: [
                        // The step, compact. The spoken sentence is the one the stepper carried
                        // ("Step 3 of 5: Setup"), unchanged: it is the harness's page anchor for
                        // measuring how far a scroll moved, so the pill changes and the anchor does not.
                        Row(
                          children: [
                            Semantics(
                              container: true,
                              label:
                                  '${pfsFmt(l10n.localeName, 'stepOf', values: {'n': '$stepIndex', 'total': '$stepTotal'})}: '
                                  '${pfs(l10n.localeName, 'stepSetup')}',
                              child: ExcludeSemantics(
                                child: Container(
                                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                                  decoration: BoxDecoration(
                                    color: TolbaColors.accent.withValues(alpha: 0.16),
                                    borderRadius: BorderRadius.circular(TolbaRadius.sm),
                                  ),
                                  child: Text(
                                    '$stepIndex / $stepTotal',
                                    textDirection: TextDirection.ltr,
                                    style: const TextStyle(fontSize: 11, fontWeight: FontWeight.w800),
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              // One line, always. The title shares its row with the step pill and the
                              // menu, and a longer translation - "Ready to print" against "جاهز
                              // للطباعة" - wrapped it to two lines, which pushed the whole list down
                              // by a line and put the first setting back under the fold in English
                              // while Arabic was fine.
                              child: Text(
                                pfs(l10n.localeName, 'setupReadyTitle'),
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w900),
                              ),
                            ),
                            // The three things the header used to spend three unlabelled icon
                            // buttons on, now one labelled menu.
                            PopupMenuButton<String>(
                              tooltip: pfs(l10n.localeName, 'setupMoreTooltip'),
                              icon: const Icon(Icons.more_horiz_rounded),
                              onSelected: (choice) {
                                switch (choice) {
                                  case 'guide':
                                    showPrintOptionsGuide(context,
                                        bridge: widget.bridge, printerId: selectedPrinter!.id);
                                  case 'status':
                                    showPrinterStatus(context,
                                        bridge: widget.bridge, printerId: selectedPrinter!.id);
                                  case 'refresh':
                                    _refreshSetup();
                                }
                              },
                              itemBuilder: (context) => [
                                if (selectedPrinter != null) ...[
                                  PopupMenuItem(
                                    value: 'guide',
                                    child: Text(bs(l10n.localeName, 'options.tooltip')),
                                  ),
                                  PopupMenuItem(
                                    value: 'status',
                                    child: Text(bs(l10n.localeName, 'status.tooltip')),
                                  ),
                                ],
                                PopupMenuItem(
                                  value: 'refresh',
                                  child: Text(pfs(l10n.localeName, 'setupRefreshTooltip')),
                                ),
                              ],
                            ),
                          ],
                        ),
                        // 51.122: a refused quick print can land here, when a document was already
                        // loaded. Without this line the person chose settings for a job the door had
                        // already refused and heard why two steps later, at the confirm screen.
                        const QuickPrintDoorLine(topPadding: 8),
// Document + printer identity, and the setting a person changes most often: the copies
                        // count lives in this card instead of a screenful below it (device run
                        // 49140686117 measured it at content y 922, about 600 px under the fold).
                        GlassCard(
                          padding: const EdgeInsets.fromLTRB(18, 14, 18, 16),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.stretch,
                            children: [
                              Row(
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
                                    // The document's own name, as the host recorded it: Arabic-first names with a
                                    // Latin model inside them read in their own direction.
                                    BidiText(
                                      setup.fileName.isNotEmpty ? setup.fileName : l10n.setupFileUnspecified,
                                      style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 17),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    const SizedBox(height: 4),
                                    // The printer and the page count share one line. The count had its own
                                    // line, and that line was the difference between the first setting
                                    // sitting nine pixels under the fold at 320x640 and being visible
                                    // without a scroll. Nothing is dropped: the count is still on the
                                    // screen, on the line that names the printer it belongs to.
                                    BidiText(
                                      '${selectedPrinter?.displayName ?? l10n.setupPrinterUnspecified} · '
                                      '${setup.pageCount > 0 ? l10n.setupPagesCount('${setup.pageCount}') : l10n.setupPagesUnavailable}',
                                      style: TextStyle(
                                        fontSize: 12,
                                        fontWeight: FontWeight.w700,
                                        color: TolbaColors.accentTextOf(context),
                                      ),
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                    ),
                                    DocKindLabel(
                                      languageCode: Localizations.localeOf(context).languageCode,
                                      docKind: _docKind,
                                    ),
                                    const SizedBox(height: 4),
                                    // Row 8.14: what the reader took off the file itself, when the host
                                    // has answered. It renders nothing before that answer.
                                    DocFactsLine(
                                      facts: widget.bridge.preview.documentFacts,
                                      locale: Localizations.localeOf(context).languageCode,
                                      formatNote: widget.bridge.preview.formatNote,
                                    ),
                                  ],
                                ),
                              ),
                            ],
                          ),
                              const SizedBox(height: 10),
                              const Divider(height: 1),
                              const SizedBox(height: 2),
                              Wrap(
                            alignment: WrapAlignment.spaceBetween,
                            crossAxisAlignment: WrapCrossAlignment.center,
                            spacing: 12,
                            runSpacing: 12,
                            children: [
                              Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                              Container(
                                padding: const EdgeInsets.all(10),
                                decoration: BoxDecoration(
                                  color: TolbaColors.primary.withValues(alpha: 0.1),
                                  borderRadius: BorderRadius.circular(TolbaRadius.md),
                                ),
                                child: const Icon(Icons.file_copy_rounded, color: TolbaColors.primary),
                              ),
                              const SizedBox(width: 16),
                              Flexible(child: Text(l10n.setupCopies, style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 18))),
                                ],
                              ),
                              Container(
                                decoration: BoxDecoration(
                                  color: Theme.of(context).colorScheme.surface.withValues(alpha: 0.5),
                                  borderRadius: BorderRadius.circular(16),
                                ),
                                child: Row(
                                  children: [
                                    // The name goes on the button's own semantics label, not only in the
                                    // tooltip. Android carries a tooltip as tooltipText, and a dump of this
                                    // screen at the state the walk stops in then shows two 48x48 clickable
                                    // nodes with no name at all (device run 49130591482), which reads as a
                                    // control that was never built. The label and the tooltip are the same
                                    // words, so what a person sees on long-press is what a screen reader says.
                                    IconButton(
                                      key: const Key('setup-copies-decrement'),
                                      tooltip: a11yLabel(context, 'fewerCopies'),
                                      onPressed: _isAvailable(support['copies'])
                                          ? () {
                                              setState(() => _copies = (_copies - 1).clamp(1, 999));
                                              widget.bridge.updatePrintDraftValue('copies', _copies);
                                            }
                                          : null,
                                      icon: Icon(Icons.remove_rounded,
                                          semanticLabel: a11yLabel(context, 'fewerCopies')),
                                    ),
                                    Padding(
                                      padding: const EdgeInsets.symmetric(horizontal: 12),
                                      child: Semantics(
                                        label: l10n.localeName == 'ar' ? 'عدد النسخ' : 'Copies',
                                        value: _copiesText(support),
                                        excludeSemantics: true,
                                        child: Text(
                                          _copiesText(support),
                                          key: const Key('setup-copies-value'),
                                          style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 20),
                                        ),
                                      ),
                                    ),
                                    IconButton(
                                      key: const Key('setup-copies-increment'),
                                      tooltip: a11yLabel(context, 'moreCopies'),
                                      onPressed: _isAvailable(support['copies'])
                                          ? () {
                                              setState(() => _copies = (_copies + 1).clamp(1, 999));
                                              widget.bridge.updatePrintDraftValue('copies', _copies);
                                            }
                                          : null,
                                      icon: Icon(Icons.add_rounded,
                                          semanticLabel: a11yLabel(context, 'moreCopies')),
                                    ),
                                  ],
                                ),
                              ),
                            // 6.27: collation is a real control, not a preset-only value. It is off by
                            // nothing and on by default, and it only means something once there is more than
                            // one copy to put in order.
                            SwitchListTile.adaptive(
                              contentPadding: EdgeInsets.zero,
                              dense: true,
                              value: _collate,
                              onChanged: _copies > 1
                                  ? (v) {
                                      setState(() => _collate = v);
                                      widget.bridge.updatePrintDraftValue('collate', v);
                                    }
                                  : null,
                              title: Text(
                                l10n.localeName == 'ar' ? 'ترتيب النسخ' : 'Collate copies',
                                style: const TextStyle(fontWeight: FontWeight.w800),
                              ),
                              subtitle: Text(
                                l10n.localeName == 'ar'
                                    ? 'كل نسخة بترتيب صفحاتها: 1،2،3 ثم 1،2،3.'
                                    : 'Each copy in page order: 1,2,3 then 1,2,3.',
                              ),
                            ),
                            // The one thing the person needs before sending, not after: when the copies will
                            // not come out collated - because they turned it off, or because the printer never
                            // reported that it can - the job still prints and this says so.
                            if (_copies > 1 && (!_collate || setup.collationSupported != true))
                              Padding(
                                padding: const EdgeInsets.only(bottom: 6),
                                child: Text(
                                  setup.collationSupported == true
                                      ? (l10n.localeName == 'ar'
                                          ? 'لن تُطبع النسخ مرتبة: الترتيب مُطفأ لهذا الطلب.'
                                          : 'The copies will not come out collated: collation is off for this job.')
                                      : (l10n.localeName == 'ar'
                                          ? 'هذه الطابعة لم تُعلن أنها ترتّب النسخ، فلن تُطبع النسخ مرتبة. الطلب سيُطبع كما هو.'
                                          : 'This printer did not report collation, so the copies will not come out collated. The job still prints.'),
                                  style: TextStyle(
                                    fontSize: 12,
                                    fontWeight: FontWeight.w700,
                                    // Amber, not red: this job is going to print. It will print differently from
                                    // what the person asked, and they can still send it. Red means a job failed,
                                    // and a red that also means "works, but not exactly as you wanted" is a red
                                    // nobody reads by the time a job really does fail.
                                    color: Theme.of(context).brightness == Brightness.dark
                                        ? TolbaColors.warningOnDark
                                        : TolbaColors.warningStrong,
                                  ),
                                ),
                              ),
                            ],
                          ),
                            ],
                          ),
                        ),
                        const SizedBox(height: 20),
                                                // Spec 50.17: the plain summary sits at the top of the setup.
                        if (selectedPrinter != null) ...[
                          // Spec 50.17: the plain summary sits at the top of the setup, folded
                          // behind one row. What the printer reports is a fact about the printer,
                          // not a setting, and the card was taking the whole first screen above
                          // the settings a person came here to change.
                          //
                          // Built by hand rather than with ExpansionTile, for the semantics: in
                          // Flutter 3.47.7 the tile never sets the expanded flag, it announces
                          // state through a live-region label and a hint (expansion_tile.dart,
                          // _buildHeader). The row below carries `expanded`, so the state is in
                          // the semantics tree as a flag, and it flips in the same tap that
                          // shows the card.
                          Semantics(
                            container: true,
                            button: true,
                            expanded: _capabilitiesOpen,
                            label: capabilitySummaryText(l10n.localeName, 'title'),
                            onTap: _toggleCapabilities,
                            child: ExcludeSemantics(
                              child: InkWell(
                                key: const ValueKey('setup-capability-row'),
                                onTap: _toggleCapabilities,
                                borderRadius: BorderRadius.circular(12),
                                child: Padding(
                                  padding: const EdgeInsets.symmetric(vertical: 8),
                                  child: Row(
                                    children: [
                                      Expanded(
                                        child: Text(
                                          capabilitySummaryText(l10n.localeName, 'title'),
                                          style: const TextStyle(
                                              fontWeight: FontWeight.w900, fontSize: 14),
                                        ),
                                      ),
                                      const SizedBox(width: 8),
                                      AnimatedRotation(
                                        turns: _capabilitiesOpen ? 0.5 : 0,
                                        // Row 50.74: zero under reduce motion, which lands the arrow on its
                                        // final angle instead of turning it there.
                                        duration: TolbaMotion.of(
                                            context, const Duration(milliseconds: 180)),
                                        child: const Icon(Icons.expand_more),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          ),
                          if (_capabilitiesOpen)
                            CapabilitySummaryCard(
                              key: ValueKey('capsum-${selectedPrinter.id}'),
                              bridge: widget.bridge,
                              printerId: selectedPrinter.id,
                              localeName: l10n.localeName,
                              // Every other card on this screen is glass; a white Material
                              // card inside the opened row read as a different widget.
                              glassSurface: true,
                              onOpenDetails: () => Navigator.of(context).push(
                                MaterialPageRoute<void>(
                                  builder: (_) => CapabilitiesScreen(
                                    bridge: widget.bridge,
                                    printerId: selectedPrinter.id,
                                  ),
                                ),
                              ),
                            ),
                          const SizedBox(height: 8),
                        ],
                        if (selectedPrinter != null)
                          SuggestionLine(
                            key: ValueKey('suggestion-${selectedPrinter.id}'),
                            bridge: widget.bridge,
                            printerId: selectedPrinter.id,
                            setup: setup,
                            readCurrent: () => <String, String>{
                              'paperSize': _paperSize,
                              'colorMode': _colorMode,
                              'duplexMode': _duplexMode,
                              'quality': _quality,
                            },
                            onApply: (values) => _applySuggestedValues(setup, values),
                            onDocKind: _setDocKind,
                          ),
                        // 34.26.b: output order. Offered only for a printer whose own Get-Printer-Attributes
                        // answer listed page-delivery-supported: IPP can carry the order the pages come out in,
                        // and RAW, LPD and PJL cannot - the file's own order prints. Where the printer reported
                        // none, this says so rather than offering a choice that would do nothing.
                        if (setup.pageDeliveryOptions.isEmpty)
                          Padding(
                            padding: const EdgeInsets.only(bottom: 6),
                            child: Text(
                              l10n.localeName == 'ar'
                                  ? 'ترتيب الإخراج غير متاح على هذه الطابعة: طريقة اتصالها لا تحمله، فتُطبع الصفحات بالترتيب الذي في الملف.'
                                  : 'Output order is not available on this printer: its connection cannot carry it, so the pages print in the order the file has.',
                              // One step down, not gone: the sentence is true and it stays. It was the
                              // loudest thing on the screen, so it drops from w700 to w500. The colour
                              // stays warningStrong on purpose - the base `warning` token reads about
                              // 2.1:1 on this glass, and an honest warning nobody can read is worse
                              // than a quiet one.
                              style: TextStyle(
                                fontSize: 12,
                                fontWeight: FontWeight.w500,
                                color: Theme.of(context).brightness == Brightness.dark
                                    ? TolbaColors.warningOnDark
                                    : TolbaColors.warningStrong,
                              ),
                            ),
                          )
                        else ...[
                          Text(
                            l10n.localeName == 'ar' ? 'ترتيب الإخراج' : 'Output order',
                            style: const TextStyle(fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            l10n.localeName == 'ar'
                                ? 'أي صفحة تخرج أولًا. لا اختيار يعني ترتيب الملف نفسه.'
                                : 'Which page comes out first. No choice means the order the file has.',
                            style: const TextStyle(fontSize: 12),
                          ),
                          const SizedBox(height: 6),
                          Wrap(
                            spacing: 8,
                            runSpacing: 4,
                            children: [
                              for (final option in setup.pageDeliveryOptions)
                                ChoiceChip(
                                  key: ValueKey('output-order-${option.id}'),
                                  label: Text(_outputOrderLabel(l10n.localeName, option.id)),
                                  selected: _outputOrder == option.id,
                                  onSelected: (selected) {
                                    // Tapping the chosen chip clears it: "no choice" has to stay reachable,
                                    // because it is the printer's own default and it is what the app sent
                                    // before this control existed.
                                    final next = selected ? option.id : '';
                                    setState(() => _outputOrder = next);
                                    widget.bridge.updatePrintDraftValue('outputOrder', next);
                                  },
                                ),
                            ],
                          ),
                        ],
                        const SizedBox(height: 20),
                        // Phase 2: one-tap presets, limited to what this printer supports.
                        SectionCard(
                          title: l10n.localeName == 'ar' ? 'إعدادات سريعة' : 'Quick presets',
                          subtitle: l10n.localeName == 'ar'
                              ? 'اختر وضعًا جاهزًا، وتقدر تعدّل أي خيار بعده'
                              : 'Pick a ready mode, then fine-tune any option',
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              PresetBar(
                                setup: setup,
                                locale: l10n.localeName,
                                activePreset: _activePreset,
                                onApply: _applyPreset,
                              ),
                              // Spec 7: the user's own presets for this printer.
                              if ((widget.bridge.selectedPrinterId ?? '').isNotEmpty) ...[
                                const SizedBox(height: 16),
                                SavedPresetsBar(
                                  bridge: widget.bridge,
                                  printerId: widget.bridge.selectedPrinterId!,
                                  locale: l10n.localeName,
                                  currentValues: () => {
                                    'quality': _quality,
                                    'colorMode': _colorMode,
                                    'duplexMode': _duplexMode,
                                    'paperSize': _paperSize,
                                    'paperSource': _paperSource,
                                    'orientation': _orientation,
                                    'mediaType': _mediaType,
                                    'copies': _copies,
                                  },
                                  onApply: (preset) => _applySavedPreset(setup, preset),
                                ),
                                // Rows 7.3/7.4: the host's verdict per preset for this printer.
                                const SizedBox(height: 16),
                                PrintPresetsPanel(
                                  bridge: widget.bridge,
                                  printerId: widget.bridge.selectedPrinterId!,
                                  onApply: (settings) => _applySavedPreset(setup, settings),
                                ),
                              ],
                              // Row 19.1: presets are picked here, so this is where they are managed from.
                              Align(
                                alignment: AlignmentDirectional.centerStart,
                                child: TextButton.icon(
                                  key: const ValueKey('setup-open-presets'),
                                  onPressed: () => widget.setSection(AppSection.presets),
                                  icon: const Icon(Icons.bookmarks_outlined, size: 18),
                                  label: Text(l10n.navPresets),
                                ),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(height: 20),
                        // Basic options — every option the payload carries, with
                        // honest disabled states.
                        SectionCard(
                          title: pfs(l10n.localeName, 'setupSectionBasics'),
                          accentHairline: true,
                          child: Column(
                            children: [
                              _optionDropdown(
                                label: l10n.setupOrientation,
                                optionKey: 'orientation',
                                options: setup.orientations,
                                value: _orientation,
                                supportState: setup.orientations.isEmpty ? 'unavailable' : 'available',
                                onChange: (v) {
                                  _orientation = v;
                                  widget.bridge.updatePrintDraftValue('orientation', v);
                                },
                              ),
                              _optionDropdown(
                                label: l10n.setupPaperSize,
                                optionKey: 'paperSize',
                                options: setup.paperSizes,
                                value: _paperSize,
                                supportState: support['paperSize'],
                                sentinelId: 'UNKNOWN',
                                sentinelLabelKey: 'setupPrinterDefault',
                                onChange: (v) {
                                  _paperSize = v;
                                  widget.bridge.updatePrintDraftValue('paperSize', v);
                                },
                              ),
                              // Spec 34.26: the margin sits with the paper it is measured against. The
                              // control asks the host what this number means on this path, and shows the
                              // host's own sentence for the limit or the clamp.
                              MarginField(
                                bridge: widget.bridge,
                                printerId: widget.bridge.selectedPrinterId ?? '',
                                protocol: _protocol,
                                value: _marginMm,
                                lang: l10n.localeName,
                                onChanged: (v) {
                                  setState(() => _marginMm = v);
                                  widget.bridge.updatePrintDraftValue('marginMillimetres', v);
                                },
                              ),
                              _optionDropdown(
                                label: l10n.setupPaperSource,
                                optionKey: 'paperSource',
                                options: setup.inputTrays,
                                value: _paperSource,
                                supportState: support['tray'],
                                sentinelId: 'AUTO',
                                sentinelLabelKey: 'setupPaperSourceAuto',
                                onChange: (v) {
                                  _paperSource = v;
                                  widget.bridge.updatePrintDraftValue('paperSource', v);
                                },
                              ),
                              // 6.19: pages per sheet. The values are the ones this printer advertised,
                              // read from the payload - nothing here is hardcoded, and a printer that
                              // advertised nothing gets no control at all rather than a dropdown holding
                              // one entry that says so. The system print framework cannot offer this at
                              // all (PrintAttributes has no number-up), so this picker is for the app's
                              // own send path only.
                              // The row is always here. A printer that reported no number-up modes gets
                              // the same read-only line the finishing field draws - it says the printer
                              // did not report it, in words - instead of the row vanishing while every
                              // other unreported option keeps its place. Nothing is offered that the
                              // printer did not advertise, and nothing that could be set is missing
                              // from the screen.
                              if (setup.pagesPerSheetModes.isEmpty)
                                Padding(
                                  key: const ValueKey('setup-option-pagesPerSheet-readonly'),
                                  padding: const EdgeInsets.only(bottom: 16),
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Text(l10n.setupPagesPerSheet,
                                          style: const TextStyle(fontWeight: FontWeight.bold)),
                                      const SizedBox(height: 4),
                                      _SupportMark(
                                        label: pfs(l10n.localeName, 'setupValueNotReported'),
                                        warn: false,
                                      ),
                                    ],
                                  ),
                                )
                              else
                                _optionDropdown(
                                  label: l10n.setupPagesPerSheet,
                                  optionKey: 'pagesPerSheet',
                                  options: [
                                    OptionItemVm(
                                        id: 'DEFAULT',
                                        label: pfs(l10n.localeName, 'setupPrinterDefault')),
                                    for (final n in setup.pagesPerSheetModes)
                                      OptionItemVm(
                                          id: '$n',
                                          label: pagesPerSheetLabel(l10n.localeName, n,
                                              formatNumeral: widget.bridge.numeralText)),
                                  ],
                                  value: _pagesPerSheet?.toString() ?? 'DEFAULT',
                                  supportState: 'available',
                                  sentinelId: 'DEFAULT',
                                  sentinelLabelKey: 'setupPrinterDefault',
                                  onChange: (v) {
                                    final n = int.tryParse(v);
                                    _pagesPerSheet = n;
                                    widget.bridge.updatePrintDraftValue('pagesPerSheet', n);
                                  },
                                ),
                              _optionDropdown(
                                label: l10n.setupColorMode,
                                optionKey: 'colorMode',
                                options: setup.colorModes,
                                value: _colorMode,
                                supportState: support['color'],
                                onChange: (v) {
                                  _colorMode = v;
                                  widget.bridge.updatePrintDraftValue('colorMode', v);
                                },
                              ),
                              // Row 50.81: the sentence that tells the user a colour job will come out
                              // without colour on this printer, where the colour choice is made. It draws
                              // nothing until the document's need and the printer's answer are both in.
                              ColourNoticeBanner(
                                bridge: widget.bridge,
                                locale: Localizations.localeOf(context).languageCode,
                              ),
                              _optionDropdown(
                                label: l10n.setupDuplex,
                                optionKey: 'duplexMode',
                                options: setup.duplexModes,
                                value: _duplexMode,
                                supportState: support['duplex'],
                                onChange: (v) {
                                  _duplexMode = v;
                                  widget.bridge.updatePrintDraftValue('duplexMode', v);
                                },
                              ),
                              _optionDropdown(
                                label: l10n.setupQuality,
                                optionKey: 'quality',
                                options: setup.qualities,
                                value: _quality,
                                supportState: support['quality'],
                                onChange: (v) {
                                  _quality = v;
                                  widget.bridge.updatePrintDraftValue('quality', v);
                                },
                              ),
                              // 34.11, and the reason it sits here rather than in the advanced card: the
                              // app's own description of that mode (settingsModeAdvancedNote) says advanced
                              // ADDS protocol, media type, scaling and the technical details. Finishing is
                              // not in that list, so a finishing the printer reported was hidden behind a
                              // mode whose own words do not cover it - a side effect of where the field was
                              // first written, not a decision the app explains. A capability the printer
                              // reported belongs on the screen.
                              _finishingField(l10n, setup),
                              if (pageRangeEnabled) ...[
                                const SizedBox(height: 8),
                                TextField(
                                  controller: _pageRangeController,
                                  decoration: InputDecoration(
                                    label: fieldLabel(l10n.setupCustomRange),
                                    hintText: l10n.setupRangeHint,
                                    prefixIcon: const Icon(Icons.pages_rounded),
                                    suffixIcon: IconButton(tooltip: a11yLabel(context, 'apply'), 
                                      icon: const Icon(Icons.check_circle_rounded, color: TolbaColors.primary),
                                      onPressed: _applySetupRange,
                                    ),
                                  ),
                                ),
                                if (_rangeError != null) ...[
                                  const SizedBox(height: 8),
                                  InlineBanner(
                                    variant: InlineBannerVariant.critical,
                                    message: _rangeError!,
                                    dense: true,
                                  ),
                                ],
                              ],
                            ],
                          ),
                        ),
                        // Not behind the mode any more. A capability the printer reported cannot be
                        // unreachable because of a display preference: the row is always here, and it
                        // is what opens the controls the mode used to hide (scaling, fit to page,
                        // actual size, protocol, media type, the professional options).
                        ...[
                          const SizedBox(height: 20),
                          SectionCard(
                            key: const ValueKey('setup-more-settings'),
                            // The tile below carries the row's own name and subtitle; a second copy in
                            // the card header said the same words twice on one screen.
                            title: '',
                            child: Theme(
                              data: Theme.of(context).copyWith(dividerColor: Colors.transparent),
                              child: ExpansionTile(
                                tilePadding: EdgeInsets.zero,
                                childrenPadding: EdgeInsets.zero,
                                shape: const Border(),
                                title: Text(
                                  pfs(l10n.localeName, 'setupMoreSettings'),
                                  style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 14),
                                ),
                                subtitle: Text(l10n.setupAdvancedSub, style: const TextStyle(fontSize: 12)),
                                children: [
                                  _optionDropdown(
                                    label: pfs(l10n.localeName, 'setupProtocolLegacy'),
                                    optionKey: 'protocol',
                                    options: setup.protocolOptions,
                                    value: _protocol,
                                    supportState: setup.protocolOptions.isEmpty ? 'unavailable' : 'available',
                                    onChange: (v) {
                                      _protocol = v;
                                      widget.bridge.updatePrintDraftValue('protocol', v);
                                    },
                                  ),
                                  _optionDropdown(
                                    label: pfs(l10n.localeName, 'setupMediaTypeLegacy'),
                                    optionKey: 'mediaType',
                                    options: setup.mediaTypes,
                                    value: _mediaType,
                                    supportState: setup.mediaTypes.isEmpty ? 'unavailable' : 'available',
                                    onChange: (v) {
                                      _mediaType = v;
                                      widget.bridge.updatePrintDraftValue('mediaType', v);
                                    },
                                  ),
                                  // 6.20 / 8.12 / 8.21: the scaling control. The modes are the printer's own list and
                                  // nothing is invented; each state of the printer's answer reads differently
                                  // (see _scalingField).
                                  _scalingField(l10n, setup, support['scaling']),
                            // Row 19.14: what the printer itself reported as professional options (Advanced only).
                                  if ((widget.bridge.selectedPrinterId ?? '').isNotEmpty)
                                    ProfessionalOptionsBlock(
                                      bridge: widget.bridge,
                                      printerId: widget.bridge.selectedPrinterId!,
                                    ),
                                ],
                              ),
                            ),
                          ),
                        ],
                        // The request box is a way to change the settings, not a setting: it sat above
                        // every one of them, so the screen opened on a text field. It is the last thing
                        // in the list now, after the settings it writes to.
                        if (selectedPrinter != null)
                          PrintRequestField(
                            bridge: widget.bridge,
                            printerId: selectedPrinter.id,
                            setup: setup,
                            readCurrent: () => <String, String>{
                              'paperSize': _paperSize,
                              'colorMode': _colorMode,
                              'duplexMode': _duplexMode,
                              'quality': _quality,
                              'paperSource': _paperSource,
                              'copies': '$_copies',
                            },
                            supportsCopies: _isAvailable(setup.support['copies']),
                            supportsTray: _isAvailable(setup.support['tray']),
                            onApply: (values) => _applySuggestedValues(setup, values),
                            onDocKind: _setDocKind,
                          ),
                        // Real warnings from the capability payload.
                        if (setup.warnings.isNotEmpty) ...[
                          const SizedBox(height: 20),
                          for (final warning in setup.warnings)
                            Padding(
                              padding: const EdgeInsets.only(bottom: 10),
                              child: InlineBanner(
                                variant: InlineBannerVariant.warning,
                                // 'setup_unavailable' is the bridge's own token for "the host did not
                                // answer this question": it has no sentence of its own, so the screen
                                // supplies the localized one. Every other warning is the host's words
                                // and is printed as it came.
                                message: warning == 'setup_unavailable'
                                    ? l10n.setupUnavailableWarning
                                    : warning,
                                dense: true,
                              ),
                            ),
                        ],
                        const SizedBox(height: 32),
                        // Row 7.3: what this send will have checked, said before the
                        // tap rather than only after a refusal.
                        _SetupValidationCaption(setup: setup, draft: widget.bridge.printDraft),
                        const SizedBox(height: 24),
                      ],
                    ),
                  ),
                  _setupActionBar(context, l10n, setup, refusal),
                ],
              );
            },
          ),
        ),
      ],
    );
  }

  /// The forward action, pinned above the tab bar so it is on screen as soon as the settings load.
  /// The settings list keeps its own scroll, and Row 7.3's caption stays at the end of that list:
  /// what was checked is read before the tap, and the tap itself is never something to scroll to.
  Widget _setupActionBar(
      BuildContext context, AppLocalizations l10n, PrintSetupVm setup, String? refusal) {
    return Container(
      padding: const EdgeInsets.fromLTRB(24, 12, 24, 12),
      color: Theme.of(context).colorScheme.surface,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          // The refusal stays here, beside the button that was refused, until the settings it was
          // about change. Main, 04:27: a refusal that disappears is unreadable for a person too.
          if (refusal != null) ...[
            InlineBanner(
              key: const ValueKey('setup-validation-held'),
              variant: InlineBannerVariant.warning,
              message: refusal,
              dense: true,
            ),
            const SizedBox(height: 10),
          ],
          Row(
            children: [
              Expanded(
                child: OutlinedButton(
                  onPressed: () => widget.setSection(AppSection.preview),
                  style: OutlinedButton.styleFrom(
                    padding: const EdgeInsets.symmetric(vertical: 20),
                    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
                  ),
                  child: Text(l10n.setupBack, style: const TextStyle(fontWeight: FontWeight.w900)),
                ),
              ),
              const SizedBox(width: 16),
              Expanded(
                flex: 2,
                child: PremiumButton(
                  // canSubmit comes from the core's capability truth.
                  onPressed: setup.canSubmit && !_validating ? () => _confirmIfValid(l10n) : null,
                  label: l10n.setupConfirmPrint,
                  icon: Icons.check_circle_rounded,
                ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

/// Row 7.3: the honest line above the confirm button - what was checked
/// against this printer, and what could not be. A field with no reported list
/// is named as not checked, never left out and never called valid.
class _SetupValidationCaption extends StatelessWidget {
  const _SetupValidationCaption({required this.setup, required this.draft});

  final PrintSetupVm? setup;
  final Map<String, dynamic> draft;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final report = validateSetupDraft(setup: setup, draft: draft);
    final scheme = Theme.of(context).colorScheme;
    // Row 7.3: the local check builds the same key-and-values items the host's refusals use
    // (setup_validation.dart, `blockedItems`), and this caption used to print the machine form beside
    // them - `paperSize: A5` - so the one place the app refuses a value before the send was the one
    // place the wording table was not used. The words are the table's now, in the language on screen,
    // and `blocked` stays as the machine form for logs and tests.
    final localReasons = report.blockedItems.isEmpty
        ? report.blocked.join('; ')
        : refusalSentences(l10n.localeName, report.blockedItems);
    // A count, not the key list: `paperSize, paperSource, duplexEdge` is the machine form, and the
    // person reading this line is being told how much of their job was checked, not what the host
    // calls its attributes. Which ones is already on screen beside each field, as a badge or as the
    // reason a field has no control.
    final lines = <String>[
      if (report.checkedFields.isEmpty)
        l10n.setupCheckedNone
      else
        l10n.setupCheckedCaption(report.checkedFields.length),
      if (report.notCheckedFields.isNotEmpty)
        l10n.setupNotCheckedCaption(report.notCheckedFields.length),
    ];
    return Padding(
      key: const ValueKey('setup-validation-caption'),
      padding: const EdgeInsets.only(bottom: 4),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (report.blocked.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(bottom: 6),
              child: Text(
                '${l10n.setupValidationBlocked} $localReasons',
                key: const ValueKey('setup-validation-local-blocked'),
                style: TextStyle(
                  color: scheme.error,
                  fontSize: TolbaType.caption,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ),
          for (final line in lines)
            Text(
              line,
              style: TextStyle(color: scheme.outline, fontSize: TolbaType.caption),
            ),
        ],
      ),
    );
  }
}

/// Small reason mark under a disabled/unknown option.
class _SupportMark extends StatelessWidget {
  const _SupportMark({required this.label, required this.warn});

  final String label;
  final bool warn;

  @override
  Widget build(BuildContext context) {
    final color = warn ? TolbaColors.warning : Theme.of(context).colorScheme.outline;
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Icon(
          warn ? Icons.block_rounded : Icons.help_outline_rounded,
          size: 13,
          color: color,
        ),
        const SizedBox(width: 4),
        // The label is a printer's own words ("not reported by this printer") and the row sits in a
        // narrow field, so it must be able to wrap instead of overflowing. p40 was the first patch to
        // put this mark inside the scaling field and it overflowed by 14 px at 400 wide.
        Flexible(
          child: BidiText(
            label,
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.w700,
              color: color,
            ),
          ),
        ),
      ],
    );
  }
}

/// 6.13-6.18: the tray options are keyed by the media-source keyword the printer itself uses
/// ("tray-1", "manual", "by-pass-tray", "tray-3", ...). A draft or a saved preset written before
/// that change holds the enum name, so it is translated here instead of being dropped as an
/// unknown option. A keyword that is already a keyword comes back unchanged.
///
/// MP is "by-pass-tray", the registered PWG media-source value. It used to be "multipurpose",
/// which is not registered at all; the host still resolves that old word to the same tray, so a
/// draft saved before this change keeps working and is passed through untouched here.
String paperSourceId(String raw) {
  switch (raw.trim().toUpperCase()) {
    case 'AUTO':
      // The screen's own id for "let the printer decide"; it never reaches the wire.
      return 'AUTO';
    case 'TRAY1':
      return 'tray-1';
    case 'TRAY2':
      return 'tray-2';
    case 'MP':
      return 'by-pass-tray';
  }
  return raw.trim();
}
