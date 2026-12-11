import '../widgets/job_retention_card.dart';
import '../widgets/scan_settings_card.dart';
import '../widgets/web_port_card.dart';
import '../widgets/a11y_labels.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import '../models/brain_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/banner.dart';
import '../widgets/confirm_sheet.dart';
import '../widgets/gradient_hero.dart';
import '../widgets/info_tile.dart';
import '../widgets/motion.dart';
import '../widgets/pill_selector.dart';
import '../widgets/premium_widgets.dart';
import '../widgets/a11y_settings_section.dart';
import '../widgets/section_card.dart';
import '../widgets/text_column_row.dart';
import '../widgets/section_header.dart';
import '../widgets/skeleton.dart';
import 'brain_strings.dart';
import 'cloud_consent_sheet.dart';
import '../dialect/arabic_dialect.dart';
import '../models/numeral_style.dart';
import 'memory_screen.dart';
import 'saved_suggestions_screen.dart';
import '../widgets/status_badge.dart';
import '../dialect/dialect_rebuild.dart';
import '../widgets/field_label.dart';

/// Settings (S5) — fully localized (ar/en), every control wired to the REAL
/// bridge surface:
///  * language → `updateLanguageCode` → `setUiPrefs(languageCode)`; the app
///    locale is derived live from bridge settings (app.dart), so switching is
///    restart-free and the note below says so honestly;
///  * theme → `updateThemeMode`; simple/advanced → [SettingsScreen.onSimpleModeChanged];
///  * discovery / printing / behavior toggles → `saveAppSettings` with per-key
///    busy state; failures surface the bridge's real error message;
///  * AI → provider via `updateAiProvider`, key lifecycle via
///    `saveAiApiKey` / `clearAiApiKey` / `getAiKeyStatus` + `aiHealthCheck`;
///  * data → `exportData` / `importData` (import asks first), web service via
///    `setWebServiceEnabled` / `getWebServiceState`.
class SettingsScreen extends StatefulWidget {
  const SettingsScreen({
    super.key,
    required this.bridge,
    required this.onSimpleModeChanged,
    required this.onReplayOnboarding,
    required this.setSection,
  });

  final TolbaBridge bridge;
  final Future<void> Function(bool value) onSimpleModeChanged;
  final VoidCallback onReplayOnboarding;
  final void Function(AppSection) setSection;

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> with DialectRebuild<SettingsScreen> {
  static const _providers = [
    'gemini',
    'openai',
    'deepseek',
    'claude',
    'xai',
    'zai',
    'groq',
    'mistral',
    'together',
    'perplexity',
    'openrouter',
  ];

  final Set<String> _busyKeys = <String>{};
  String? _settingsError;

  // AI key lifecycle.
  AiKeyStatusResult? _keyStatus;
  bool _loadingKeyStatus = true;
  bool _savingKey = false;
  bool _clearingKey = false;
  String? _keyFeedback;
  AiHealthVm? _health;
  bool _checkingHealth = false;
  BrainConsentVm? _consent;
  final TextEditingController _keyField = TextEditingController();

  // Data transfer.
  bool _busyTransfer = false;
  String? _lastExportPath;
  String? _dataError;

  // Web service.
  bool _busyWeb = false;

  // Per-event notification switches (null = host does not provide them).
  Map<String, bool>? _notifPrefs;

  // SNMP community (advanced discovery option that exists in the VM).
  late final TextEditingController _snmpField =
      TextEditingController(text: widget.bridge.settings.snmpCommunity);

  // Row 18.1: the "add a paper type price" row.
  final TextEditingController _costTypeName = TextEditingController();
  final TextEditingController _costTypePrice = TextEditingController();

  @override
  void initState() {
    super.initState();
    _refreshKeyStatus();
    _refreshConsent();
    _refreshWebState();
    _loadNotifPrefs();
  }

  /// 50.72: Western or Arabic-Indic digits. Saved by the host; if the host does
  /// not keep it the choice goes back and the user is told.
  Future<void> _pickNumerals(BuildContext context) async {
    final bridge = widget.bridge;
    final picked = await showDialog<NumeralStyle>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: const Text('الأرقام'),
        children: [
          for (final o in const <(NumeralStyle, String)>[
            (NumeralStyle.western, '0123456789  أرقام عربية'),
            (NumeralStyle.hindi, '٠١٢٣٤٥٦٧٨٩  أرقام هندية'),
          ])
            SimpleDialogOption(
              key: Key('numeral-option-${o.$1.name}'),
              onPressed: () => Navigator.of(ctx).pop(o.$1),
              child: Semantics(
                inMutuallyExclusiveGroup: true,
                checked: bridge.numerals.value == o.$1,
                child: Row(
                  children: [
                    Icon(
                      bridge.numerals.value == o.$1
                          ? Icons.radio_button_checked_rounded
                          : Icons.radio_button_unchecked_rounded,
                      size: 20,
                    ),
                    const SizedBox(width: 12),
                    Expanded(child: Text(o.$2)),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
    if (picked == null || !mounted) return;
    final saved = await bridge.numerals.choose(picked);
    if (!mounted || saved) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('لم يُحفظ اختيار الأرقام، حاول مرة أخرى')),
    );
  }

  Future<void> _pickDialect(BuildContext context) async {
    const options = <(ArabicDialectPref, String)>[
      (ArabicDialectPref.auto, 'dialect.auto'),
      (ArabicDialectPref.cairene, 'dialect.cairene'),
      (ArabicDialectPref.alexandrian, 'dialect.alexandrian'),
      (ArabicDialectPref.saidi, 'dialect.saidi'),
    ];
    final picked = await showDialog<ArabicDialectPref>(
      context: context,
      builder: (ctx) => SimpleDialog(
        title: Text(bs('ar', 'dialect.title')),
        children: [
          for (final o in options)
            SimpleDialogOption(
              onPressed: () => Navigator.of(ctx).pop(o.$1),
              child: Semantics(
                inMutuallyExclusiveGroup: true,
                checked: DialectState.pref == o.$1,
                child: Row(
                children: [
                  Icon(
                    DialectState.pref == o.$1
                        ? Icons.radio_button_checked_rounded
                        : Icons.radio_button_unchecked_rounded,
                    size: 20,
                  ),
                  const SizedBox(width: 12),
                  Expanded(child: Text(bs('ar', o.$2))),
                ],
              ),
              ),
            ),
        ],
      ),
    );
    if (picked == null || !mounted) return;
    DialectState.setPref(picked);
    setState(() {});
  }

  Future<void> _loadNotifPrefs() async {
    final prefs = await widget.bridge.getNotificationPrefs();
    if (mounted) setState(() => _notifPrefs = prefs);
  }

  Future<void> _setNotifPref(String key, bool value) async {
    final before = _notifPrefs;
    if (before == null) return;
    setState(() => _notifPrefs = {...before, key: value});
    final saved = await widget.bridge.setNotificationPref(key, value);
    if (!mounted) return;
    // Failed save: go back to what the device actually holds.
    setState(() => _notifPrefs = saved ?? before);
  }

  List<Widget> _notifEventRows(bool ar) {
    final prefs = _notifPrefs;
    if (prefs == null) return const <Widget>[];
    final rows = <(String, String, String)>[
      ('printerOffline', ar ? 'الطابعة غير متصلة' : 'Printer offline',
          ar ? 'تنبيه لما الطابعة تفصل' : 'Alert when a printer goes offline'),
      ('paperOut', ar ? 'نفاد الورق' : 'Out of paper',
          ar ? 'تنبيه لما الورق يخلص' : 'Alert when paper runs out'),
      ('tonerLow', ar ? 'الحبر أو التونر منخفض' : 'Ink or toner low',
          ar ? 'تنبيه لما المستوى ينزل' : 'Alert when a level gets low'),
      ('jobCompleted', ar ? 'اكتمال الطباعة' : 'Print completed',
          ar ? 'تنبيه لما المهمة تخلص' : 'Alert when a job finishes'),
    ];
    return [
      for (final r in rows) ...[
        Material(
          type: MaterialType.transparency,
          child: SwitchListTile.adaptive(
            key: ValueKey('notif-pref-${r.$1}'),
            contentPadding: const EdgeInsetsDirectional.only(start: 36, end: 16),
            value: prefs[r.$1] ?? false,
            onChanged: (v) => _setNotifPref(r.$1, v),
            title: Text(r.$2, style: const TextStyle(fontWeight: FontWeight.w700)),
            subtitle: Text(r.$3, style: const TextStyle(fontSize: 12)),
          ),
        ),
      ],
    ];
  }

  @override
  void dispose() {
    _keyField.dispose();
    _snmpField.dispose();
    _costTypeName.dispose();
    _costTypePrice.dispose();
    super.dispose();
  }

  // -----------------------------------------------------------------------
  // Real bridge actions
  // -----------------------------------------------------------------------

  /// The bridge reports `saveAppSettings` failures through its bootstrap
  /// message (the method itself never throws across the UI boundary). Surface
  /// that real message here instead of pretending every save succeeded. The
  /// 20s watchdog guarantees the busy flag resets even if the host wedges.
  Future<void> _saveSetting(String busyKey, Map<String, dynamic> patch) async {
    if (_busyKeys.contains(busyKey)) return;
    setState(() {
      _busyKeys.add(busyKey);
      _settingsError = null;
    });
    final before = widget.bridge.bootstrapMessage;
    try {
      await widget.bridge
          .saveAppSettings(patch)
          .timeout(const Duration(seconds: 20), onTimeout: () {});
    } catch (_) {
      // saveAppSettings degrades internally; nothing extra to surface.
    }
    if (!mounted) return;
    setState(() {
      _busyKeys.remove(busyKey);
      final after = widget.bridge.bootstrapMessage;
      // The bridge reports a failed save by replacing bootstrapMessage, in its
      // own words. Match that change instead of an exact wording, so a copy
      // edit cannot turn a failed save into a silent one (50.42).
      _settingsError = (after != before && after.isNotEmpty) ? after : null;
    });
  }

  /// Saves one of the host settings that are verified by the host's answer (see
  /// [TolbaBridge.saveRuntimeSettings]). Says so when the host did not keep the value.
  Future<void> _saveRuntime(String busyKey, {bool? fingerprint, bool? pairing}) async {
    if (_busyKeys.contains(busyKey)) return;
    final lang = Localizations.localeOf(context).languageCode;
    setState(() {
      _busyKeys.add(busyKey);
      _settingsError = null;
    });
    SettingsSaveOutcome outcome;
    try {
      outcome = await widget.bridge
          .saveRuntimeSettings(
            advancedWebFingerprint: fingerprint,
            localWebServicePairingRequired: pairing,
          )
          .timeout(const Duration(seconds: 20), onTimeout: () => SettingsSaveOutcome.failed);
    } catch (_) {
      outcome = SettingsSaveOutcome.failed;
    }
    if (!mounted) return;
    setState(() {
      _busyKeys.remove(busyKey);
      final bridgeMessage = widget.bridge.bootstrapMessage;
      _settingsError = switch (outcome) {
        SettingsSaveOutcome.saved => null,
        SettingsSaveOutcome.notStored => sc(lang, 'runtimeNotStored'),
        SettingsSaveOutcome.failed =>
          bridgeMessage.isNotEmpty ? bridgeMessage : sc(lang, 'runtimeFailed'),
      };
    });
  }

  /// A toggle for a host setting that may be unreported. Null is shown as "not reported" and the
  /// switch is locked, never as an off the user did not choose.
  Widget _hostToggleRow({
    required String busyKey,
    required String title,
    required String subtitle,
    required bool? value,
    required ValueChanged<bool> onChanged,
  }) {
    if (value != null) {
      return _toggleRow(
        busyKey: busyKey,
        title: title,
        subtitle: subtitle,
        value: value,
        onChanged: onChanged,
        rowKey: 'settings.$busyKey',
      );
    }
    return Material(
      type: MaterialType.transparency,
      child: SwitchListTile.adaptive(
        key: ValueKey('settings.$busyKey'),
        value: false,
        onChanged: null,
        title: Text(title, style: const TextStyle(fontWeight: FontWeight.w800)),
        subtitle: Text(sc(Localizations.localeOf(context).languageCode, 'hostNotReported'),
            style: const TextStyle(fontSize: 12)),
      ),
    );
  }

  /// Reads the consent record so the AI section can say, plainly, when the
  /// current wording has not been accepted yet (a version bump lands here).
  Future<void> _refreshConsent() async {
    BrainConsentVm? consent;
    try {
      consent = await widget.bridge.getCloudConsent().timeout(const Duration(seconds: 10));
    } catch (_) {
      consent = null;
    }
    if (!mounted) return;
    setState(() => _consent = consent);
  }

  Future<void> _refreshKeyStatus() async {
    setState(() => _loadingKeyStatus = true);
    AiKeyStatusResult? status;
    try {
      status =
          await widget.bridge.getAiKeyStatus().timeout(const Duration(seconds: 20));
    } catch (e) {
      // A wedged host shows the honest unavailable banner (null status),
      // never an eternal skeleton.
      status = null;
    }
    if (!mounted) return;
    setState(() {
      _keyStatus = status;
      _loadingKeyStatus = false;
    });
  }

  Future<void> _refreshWebState() async {
    await widget.bridge.getWebServiceState();
  }

  Future<void> _runHealthCheck() async {
    setState(() => _checkingHealth = true);
    try {
      final health = await widget.bridge.aiHealthCheck().timeout(const Duration(seconds: 20));
      if (!mounted) return;
      setState(() {
        _health = health;
        _checkingHealth = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _health = null;
        _checkingHealth = false;
        _keyFeedback = e.toString();
      });
    }
  }

  Future<void> _saveKey() async {
    final key = _keyField.text.trim();
    if (key.isEmpty || _savingKey) return;
    final l10n = AppLocalizations.of(context);
    setState(() {
      _savingKey = true;
      _keyFeedback = null;
    });
    final lang = Localizations.localeOf(context).languageCode;
    // A provider must be chosen explicitly (no hidden default).
    if (!_providers.contains(widget.bridge.settings.aiProvider)) {
      setState(() {
        _savingKey = false;
        _keyFeedback = bs(lang, 'provider.required');
      });
      return;
    }
    // Consent first, fail closed: the key is saved only after the user
    // accepted the current consent version and the host recorded it.
    final consentOk = await _ensureCloudConsent(lang);
    if (!mounted) return;
    if (consentOk != null) {
      setState(() {
        _savingKey = false;
        _keyFeedback = consentOk;
      });
      return;
    }
    BridgeOpResult result;
    try {
      result = await widget.bridge.saveAiApiKey(key).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = BridgeOpResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    if (result.available && result.ok) {
      setState(() {
        _savingKey = false;
        _keyFeedback = l10n.keySavedMessage;
        _keyField.clear();
      });
      await _refreshKeyStatus();
      await _runHealthCheck();
    } else {
      setState(() {
        _savingKey = false;
        _keyFeedback = _opErrorText(result.error, result.message, result.available);
      });
    }
  }

  /// Returns null when consent for the current version is recorded, or the
  /// message to show when it is not (declined, or the host could not record).
  Future<String?> _ensureCloudConsent(String lang) async {
    final consent = await widget.bridge.getCloudConsent();
    if (!consent.ok) return bs(lang, 'consent.failed');
    if (consent.coversProvider(widget.bridge.settings.aiProvider)) return null;
    if (!mounted) return bs(lang, 'consent.failed');
    final accepted = await showCloudConsent(
      context,
      languageCode: lang,
      providerName: widget.bridge.settings.aiProvider.toUpperCase(),
    );
    if (!accepted) return bs(lang, 'consent.declined');
    final saved = await widget.bridge
        .setCloudConsent(
            accepted: true,
            version: consent.currentVersion,
            providerId: widget.bridge.settings.aiProvider);
    return saved.ok ? null : bs(lang, 'consent.failed');
  }

  Future<void> _clearKey() async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.clearKey,
      message: sc(Localizations.localeOf(context).languageCode, 'clearKeyConfirmBody'),
      confirmLabel: l10n.genericConfirm,
      cancelLabel: l10n.genericCancel,
      icon: Icons.key_off_rounded,
    );
    if (!confirmed || _clearingKey) return;
    setState(() {
      _clearingKey = true;
      _keyFeedback = null;
    });
    BridgeOpResult result;
    try {
      result = await widget.bridge.clearAiApiKey().timeout(const Duration(seconds: 20));
    } catch (e) {
      result = BridgeOpResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    if (result.available && result.ok) {
      // Removing the key also withdraws cloud consent (best effort here; the
      // host revokes it on key removal too).
      await widget.bridge.setCloudConsent(accepted: false, version: 0);
      if (!mounted) return;
      setState(() {
        _clearingKey = false;
        _keyFeedback = l10n.keyClearedMessage;
      });
      await _refreshKeyStatus();
      await _runHealthCheck();
    } else {
      setState(() {
        _clearingKey = false;
        _keyFeedback = _opErrorText(result.error, result.message, result.available);
      });
    }
  }

  Future<void> _exportData(String kind) async {
    if (_busyTransfer) return;
    final l10n = AppLocalizations.of(context);
    setState(() {
      _busyTransfer = true;
      _dataError = null;
    });
    FileTransferResult result;
    try {
      result = await widget.bridge.exportData(kind).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = FileTransferResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    if (result.available && result.ok && result.path.isNotEmpty) {
      setState(() {
        _busyTransfer = false;
        _lastExportPath = result.path;
      });
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(l10n.exportSuccess(isolateValue(result.path)))));
    } else {
      setState(() {
        _busyTransfer = false;
        _dataError = _opErrorText(result.error, result.message, result.available);
      });
    }
  }

  Future<void> _importData(String kind) async {
    if (_busyTransfer) return;
    final l10n = AppLocalizations.of(context);
    final confirmed = await showConfirmSheet(
      context,
      title: l10n.importTitle,
      message: sc(Localizations.localeOf(context).languageCode, 'importConfirmBody'),
      confirmLabel: l10n.genericConfirm,
      cancelLabel: l10n.genericCancel,
      icon: Icons.download_rounded,
      danger: false,
    );
    if (!confirmed) return;
    setState(() {
      _busyTransfer = true;
      _dataError = null;
    });
    // No clock on this call. The host is waiting for the user to pick a file, and a
    // timer that fires while a system picker is open tells the user the import failed
    // while the host is still waiting - and then applies it the moment they pick.
    // The only bound lives in the host, around reading the file they chose.
    final result = await widget.bridge.importData(kind);
    if (!mounted) return;
    if (result.cancelled) {
      // Backing out of the picker is a decision, not a failure: no error, no copy.
      setState(() => _busyTransfer = false);
      return;
    }
    if (result.available && result.ok) {
      final count =
          result.importedPrinters + (result.importedJobs ?? 0);
      setState(() => _busyTransfer = false);
      // A settings file brings in no printers or jobs, so it must not claim "0 imported".
      final doneText = kind == 'settingsJson'
          ? sc(Localizations.localeOf(context).languageCode, 'importSettingsDone')
          : l10n.importSuccess(count);
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(content: Text(doneText)));
    } else {
      setState(() {
        _busyTransfer = false;
        _dataError = _transferErrorText(result.error, result.message, result.available);
      });
    }
  }

  Future<void> _toggleWeb(bool enabled) async {
    if (_busyWeb) return;
    setState(() => _busyWeb = true);
    WebServiceOpResult result;
    try {
      result =
          await widget.bridge.setWebServiceEnabled(enabled).timeout(const Duration(seconds: 20));
    } catch (e) {
      result = WebServiceOpResult(available: true, ok: false, error: 'TIMEOUT', message: '$e');
    }
    if (!mounted) return;
    setState(() => _busyWeb = false);
    if (!result.ok) {
      ScaffoldMessenger.of(context)
        ..hideCurrentSnackBar()
        ..showSnackBar(SnackBar(
          content: BidiText(
            _opErrorText(result.error, result.message, result.available),
          ),
        ));
    } else {
      await widget.bridge.getWebServiceState();
    }
    // bridge hydrates webService on success; a rebuild follows its notify.
  }

  String _opErrorText(String error, String message, bool available) {
    if (!available) return AppLocalizations.of(context).bridgeFeatureUnavailable;
    return _transferErrorText(error, message, available);
  }

  /// Turns a host failure into copy the app would actually say.
  ///
  /// The host puts its reason in the platform message (the code arrives as
  /// flutter_bridge_error), so this keys on the token inside the message rather
  /// than on the code. An unknown failure gets one honest generic line - never
  /// the raw message, which is English and, for a parse failure, the parser's
  /// own words.
  String _transferErrorText(String error, String message, bool available) {
    final lang = Localizations.localeOf(context).languageCode;
    if (!available) return AppLocalizations.of(context).bridgeFeatureUnavailable;
    final raw = '$error $message'.toUpperCase();
    if (raw.contains('TIMEOUT')) return sc(lang, 'errTransferTimeout');
    if (raw.contains('IMPORT_PICKER_UNAVAILABLE')) return sc(lang, 'errImportNoPicker');
    if (raw.contains('IMPORT_ALREADY_IN_PROGRESS')) return sc(lang, 'errImportBusy');
    if (raw.contains('IMPORT_PARSE_FAILED')) return sc(lang, 'errImportParse');
    if (raw.contains('IMPORT_READ_FAILED')) return sc(lang, 'errImportRead');
    // A refusal is the app declining, not a fault: say so without the host's own wording.
    if (raw.contains('REFUSED')) return sc(lang, 'errTransferRefused');
    if (raw.contains('UNSUPPORTED_KIND') ||
        raw.contains('UNKNOWN_IMPORT_KIND') ||
        raw.contains('UNKNOWN_EXPORT_KIND')) {
      return sc(lang, 'errTransferUnsupportedKind');
    }
    return sc(lang, 'errTransferGeneric');
  }

  // -----------------------------------------------------------------------
  // Build
  // -----------------------------------------------------------------------

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final settings = widget.bridge.settings;
    final lang = Localizations.localeOf(context).languageCode;

    return Stack(
      children: [
        const BackgroundGlows(),
        SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(24),
            children: [
              SectionHeader(
                title: l10n.settingsTitle,
                subtitle: l10n.settingsSubtitle,
              ),
              const SizedBox(height: 24),
              _buildHeaderCard(context, l10n, settings, lang),
              const SizedBox(height: 20),
              _buildLanguageSection(context, l10n, settings, lang),
              const SizedBox(height: 20),
              _buildThemeSection(context, l10n, settings),
              const SizedBox(height: 20),
              ..._buildDefaultPrinterSection(lang),
              // One slot, always present. A banner inserted here would shift
              // every child below it, and the unkeyed sections would lose
              // their state on each failed save (an open field, a switch that
              // is rolling back), which is how a failed save starts to look
              // saved.
              _settingsErrorSlot(lang),
              _buildDiscoverySection(context, l10n, settings),
              const SizedBox(height: 20),
              _buildPrintingSection(context, l10n, settings),
              const SizedBox(height: 20),
              _buildCostSection(context, settings),
              const SizedBox(height: 20),
              _buildBehaviorSection(context, l10n, settings),
              const SizedBox(height: 20),
              _buildA11ySection(context, settings),
              const SizedBox(height: 20),
              _buildAiSection(context, l10n, settings, lang),
              const SizedBox(height: 20),
              _buildDataSection(context, l10n, lang),
              const SizedBox(height: 20),
              _buildToolsSection(context, l10n),
              const SizedBox(height: 32),
              _buildFooter(context, l10n),
              const SizedBox(height: 24),
            ],
          ),
        ),
      ],
    );
  }

  Widget _settingsErrorSlot(String lang) {
    final detail = _settingsError;
    if (detail == null) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 16),
      child: InlineBanner(
        variant: InlineBannerVariant.critical,
        // The app says what happened in its own language; the bridge's own
        // words stay underneath as the detail, never as the headline.
        message: '${sc(lang, 'saveFailed')}\n$detail',
      ),
    );
  }

  Widget _buildHeaderCard(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
    String lang,
  ) {
    return StaggeredEntrance(
      index: 0,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: GradientHeroCard(
        leadingIcon: Icons.print_rounded,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'TolbaPrint',
              style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                    color: TolbaSchemeEx.light().onGradient,
                    fontWeight: FontWeight.w800,
                  ),
            ),
            const SizedBox(height: 4),
            Text(
              widget.bridge.appVersion.isNotEmpty
                  ? l10n.settingsVersionLine(widget.bridge.appVersion)
                  : l10n.settingsVersionPlain,
              style: TextStyle(
                color: Colors.white.withValues(alpha: 0.85),
                fontSize: TolbaType.secondary,
                fontWeight: FontWeight.w700,
              ),
            ),
            const SizedBox(height: 16),
            Row(
              children: [
                Expanded(
                  child: PillSelector<bool>(
                    items: [
                      PillSelectorItem(
                        value: true,
                        label: sc(lang, 'modeSimple'),
                        icon: Icons.widgets_rounded,
                      ),
                      PillSelectorItem(
                        value: false,
                        label: sc(lang, 'modeAdvanced'),
                        icon: Icons.engineering_rounded,
                      ),
                    ],
                    value: settings.simpleMode,
                    onSelected: (v) => widget.onSimpleModeChanged(v),
                    scrollable: false,
                  ),
                ),
              ],
            ),
            // Rows 19.13/19.14: say what the chosen mode does. Both modes read the same data; Advanced only shows more of it.
            const SizedBox(height: 8),
            Text(
              settings.simpleMode ? l10n.settingsModeSimpleNote : l10n.settingsModeAdvancedNote,
              key: const ValueKey('settings-mode-note'),
              style: TextStyle(
                color: Colors.white.withValues(alpha: 0.85),
                fontSize: TolbaType.secondary,
                fontWeight: FontWeight.w600,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildLanguageSection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
    String lang,
  ) {
    return StaggeredEntrance(
      index: 1,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: sc(lang, 'settingsGroupLanguage'),
        // The badge and the selected pill name the STORED choice ('system'
        // included), while the words themselves follow the language the app
        // resolved - reading the resolved code here would show "Arabic"
        // selected on a phone whose setting is "System".
        trailing: StatusBadge(
          label: settings.languageCode == 'en'
              ? sc(lang, 'langEnglish')
              : (settings.languageCode == 'ar'
                  ? sc(lang, 'langArabic')
                  : sc(lang, 'langSystem')),
          variant: StatusBadgeVariant.ok,
          dense: true,
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            PillSelector<String>(
              items: [
                PillSelectorItem(
                  value: 'system',
                  label: sc(lang, 'langSystem'),
                  icon: Icons.settings_suggest_rounded,
                ),
                PillSelectorItem(
                  value: 'ar',
                  label: sc('ar', 'langArabic'),
                  icon: Icons.translate_rounded,
                ),
                PillSelectorItem(
                  value: 'en',
                  label: sc('en', 'langEnglish'),
                  icon: Icons.translate_rounded,
                ),
              ],
              value: (settings.languageCode == 'en' ||
                      settings.languageCode == 'ar')
                  ? settings.languageCode
                  : 'system',
              onSelected: (code) => widget.bridge.updateLanguageCode(code),
            ),
            const SizedBox(height: 10),
            Text(
              sc(lang, 'langAppliesLive'),
              style: TextStyle(
                color: Theme.of(context).colorScheme.outline,
                fontSize: TolbaType.caption,
              ),
            ),
          ],
        ),
      ),
    );
  }


  // Row 20.2 Default Printer: the host flag, set through setDefaultPrinter. Shown only when
  // the host reported printers; the selection is the printer the host marks default, and
  // nothing is selected when none is marked.
  List<Widget> _buildDefaultPrinterSection(String lang) {
    final printers = widget.bridge.printers;
    if (printers.isEmpty) return const [];
    String? current;
    for (final p in printers) {
      if (p.isDefault) current = p.id;
    }
    return [
      SectionCard(
        key: const ValueKey('settings-default-printer'),
        title: sc(lang, 'defaultPrinterTitle'),
        child: DropdownButtonFormField<String>(
          key: ValueKey('settings-default-printer-field-${current ?? 'none'}'),
          initialValue: current,
          isExpanded: true,
          hint: Text(sc(lang, 'defaultPrinterNone')),
          items: [
            for (final p in printers)
              // The same control as print_setup_screen.dart's printer dropdown, which already isolates the name.
              DropdownMenuItem(value: p.id, child: BidiText(p.displayName, overflow: TextOverflow.ellipsis)),
          ],
          onChanged: (id) async {
            if (id == null || id == current) return;
            final r = await widget.bridge.setDefaultPrinter(id);
            if (!mounted) return;
            setState(() => _settingsError = r.ok ? null : (r.message.isNotEmpty ? r.message : sc(lang, 'defaultPrinterFailed')));
          },
        ),
      ),
      const SizedBox(height: 20),
    ];
  }

  Widget _buildThemeSection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
  ) {
    return StaggeredEntrance(
      index: 2,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsAppearance,
        subtitle: l10n.settingsAppearanceSub,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            PillSelector<ThemeMode>(
              items: [
                PillSelectorItem(
                  value: ThemeMode.light,
                  label: l10n.settingsThemeLight,
                  icon: Icons.light_mode_rounded,
                ),
                PillSelectorItem(
                  value: ThemeMode.dark,
                  label: l10n.settingsThemeDark,
                  icon: Icons.dark_mode_rounded,
                ),
                // Row 50.79: the third choice the store could not hold. It is stored as the mode now, so
                // choosing it survives the next launch instead of reading back as light.
                PillSelectorItem(
                  value: ThemeMode.system,
                  label: l10n.settingsThemeAuto,
                  icon: Icons.brightness_auto_rounded,
                ),
              ],
              value: settings.themeMode,
              onSelected: (mode) => widget.bridge.updateThemeMode(mode),
            ),
            // Row 50.79: the choice survives a restart now, so the screen says what it will do instead of
            // leaving the user to find out on the next launch. The sentence names the device and the
            // restart, because those are the two things "Automatic" was silent about.
            if (settings.themeMode == ThemeMode.system) ...[
              const SizedBox(height: TolbaSpacing.sm),
              Text(
                l10n.settingsThemeAutoHint,
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _toggleRow({
    required String busyKey,
    required String title,
    required String subtitle,
    required bool value,
    required ValueChanged<bool> onChanged,
    String? rowKey,
  }) {
    final busy = _busyKeys.contains(busyKey);
    // ListTiles need a Material between them and SectionCard's decorated
    // surface, or their ink splashes are hidden (framework assert in tests).
    return Material(
      type: MaterialType.transparency,
      child: SwitchListTile.adaptive(
        key: rowKey == null ? null : ValueKey(rowKey),
        value: value,
        // Keeps the row tappable-but-busy: the switch locks while the real
        // save round-trip is in flight.
        onChanged: busy ? null : onChanged,
        title: Text(title, style: const TextStyle(fontWeight: FontWeight.w800)),
        subtitle: busy
            ? Text(sc(Localizations.localeOf(context).languageCode, 'savingLabel'),
                style: const TextStyle(fontSize: 12))
            : Text(subtitle, style: const TextStyle(fontSize: 12)),
      ),
    );
  }

  Widget _divider() => const Divider(indent: 20, endIndent: 20, height: 1);

  Widget _buildDiscoverySection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
  ) {
    final lang = Localizations.localeOf(context).languageCode;
    return StaggeredEntrance(
      index: 3,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsGroupDiscovery,
        child: Column(
          children: [
            _hostToggleRow(
              busyKey: 'lanDiscoveryEnabled',
              title: l10n.settingsLanDiscovery,
              subtitle: l10n.settingsLanDiscoverySub,
              value: settings.lanDiscoveryEnabled,
              onChanged: (v) => _saveSetting('lanDiscoveryEnabled', {'lanDiscoveryEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'mdnsEnabled',
              title: l10n.settingsMdnsTitle,
              subtitle: l10n.settingsMdnsSub,
              value: settings.mdnsEnabled,
              onChanged: (v) => _saveSetting('mdnsEnabled', {'mdnsEnabled': v}),
            ),
            _divider(),
            _toggleRow(
              busyKey: 'snmpEnabled',
              title: l10n.settingsSnmpTitle,
              subtitle: l10n.settingsSnmpSub,
              value: settings.snmpEnabled,
              onChanged: (v) => _saveSetting('snmpEnabled', {'snmpEnabled': v}),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 4, 20, 8),
              // Named for the same reason the scan card's fields are: labelText does not reach the
              // accessibility tree, so without this the field is an unnamed edit box.
              child: Semantics(
                container: true,
                explicitChildNodes: true,
                label: sc(lang, 'snmpCommunityLabel'),
                child: TextField(
                controller: _snmpField,
                enabled: !_busyKeys.contains('snmpCommunity'),
                onSubmitted: (value) => _saveSetting('snmpCommunity', {
                  'snmpCommunity': value.trim().isEmpty ? 'public' : value.trim(),
                }),
                decoration: InputDecoration(
                  isDense: true,
                  label: fieldLabel(sc(lang, 'snmpCommunityLabel')),
                  helperText: sc(lang, 'snmpCommunityHint'),
                  suffixIcon: IconButton(tooltip: a11yLabel(context, 'apply'), 
                    icon: const Icon(Icons.check_rounded, size: 20),
                    onPressed: () => _saveSetting('snmpCommunity', {
                      'snmpCommunity': _snmpField.text.trim().isEmpty
                          ? 'public'
                          : _snmpField.text.trim(),
                    }),
                  ),
                ),
              ),
              ),
            ),
            _divider(),
            ScanSettingsCard(
              settings: settings,
              languageCode: lang,
              onSave: widget.bridge.saveScanSettings,
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'wifiDirectEnabled',
              title: sc(lang, 'wifiDirectTitle'),
              subtitle: sc(lang, 'wifiDirectSub'),
              value: settings.wifiDirectEnabled,
              onChanged: (v) => _saveSetting('wifiDirectEnabled', {'wifiDirectEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'bluetoothDiscoveryEnabled',
              title: sc(lang, 'btDiscoveryTitle'),
              subtitle: sc(lang, 'btDiscoverySub'),
              value: settings.bluetoothDiscoveryEnabled,
              onChanged: (v) => _saveSetting('bluetoothDiscoveryEnabled', {'bluetoothDiscoveryEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'usbDiscoveryEnabled',
              title: sc(lang, 'usbDiscoveryTitle'),
              subtitle: sc(lang, 'usbDiscoverySub'),
              value: settings.usbDiscoveryEnabled,
              onChanged: (v) => _saveSetting('usbDiscoveryEnabled', {'usbDiscoveryEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'nfcDiscoveryEnabled',
              title: sc(lang, 'nfcDiscoveryTitle'),
              subtitle: sc(lang, 'nfcDiscoverySub'),
              value: settings.nfcDiscoveryEnabled,
              onChanged: (v) => _saveSetting('nfcDiscoveryEnabled', {'nfcDiscoveryEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'vendorFallbackEnabled',
              title: l10n.settingsVendorFallback,
              subtitle: l10n.settingsVendorFallbackSub,
              value: settings.vendorFallbackEnabled,
              onChanged: (v) =>
                  _saveSetting('vendorFallbackEnabled', {'vendorFallbackEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'advancedWebFingerprint',
              title: sc(lang, 'fingerprintTitle'),
              subtitle: sc(lang, 'fingerprintSub'),
              value: settings.advancedWebFingerprint,
              onChanged: (v) => _saveRuntime('advancedWebFingerprint', fingerprint: v),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildPrintingSection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
  ) {
    return StaggeredEntrance(
      index: 4,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsGroupPrinting,
        child: Column(
          children: [
            _hostToggleRow(
              busyKey: 'ippJobPollingEnabled',
              title: l10n.settingsIppPolling,
              subtitle: l10n.settingsIppPollingSub,
              value: settings.ippJobPollingEnabled,
              onChanged: (v) =>
                  _saveSetting('ippJobPollingEnabled', {'ippJobPollingEnabled': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'eventNotificationsEnabled',
              title: l10n.settingsEventNotifications,
              subtitle: l10n.settingsEventNotificationsSub,
              value: settings.eventNotificationsEnabled,
              onChanged: (v) =>
                  _saveSetting('eventNotificationsEnabled', {'eventNotificationsEnabled': v}),
            ),
            if (settings.eventNotificationsEnabled == true)
              ..._notifEventRows(Localizations.localeOf(context).languageCode == 'ar'),
            _divider(),
            _toggleRow(
              busyKey: 'ippAllowSelfSignedTls',
              title: l10n.settingsSelfSignedTls,
              subtitle: l10n.settingsSelfSignedTlsSub,
              value: settings.ippAllowSelfSignedTls,
              onChanged: (v) =>
                  _saveSetting('ippAllowSelfSignedTls', {'ippAllowSelfSignedTls': v}),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildCostSection(BuildContext context, AppSettingsVm settings) {
    final lang = Localizations.localeOf(context).languageCode;
    String t(String k) => sc(lang, k);
    Widget field(String label, String key, double value) => Padding(
          padding: const EdgeInsets.only(bottom: 10),
          child: TextFormField(
            initialValue: value == 0 ? '' : value.toString(),
            keyboardType: const TextInputType.numberWithOptions(decimal: true),
            decoration: InputDecoration(label: fieldLabel(label), isDense: true),
            onFieldSubmitted: (raw) {
              final parsed = double.tryParse(raw.trim());
              if (parsed == null || parsed < 0) return;
              _saveSetting(key, {key: parsed});
            },
          ),
        );
    Widget typePrice(String type, double price) => Padding(
          padding: const EdgeInsets.only(bottom: 8),
          child: CostTypeRow(
            type: type,
            price: price,
            priceLabel: t('costPerTypePrice'),
            removeTooltip: t('costTypeRemove'),
            onPriceSubmitted: (parsed) => _savePaperCost(type, parsed),
            onRemove: () => _removePaperCost(type),
          ),
        );
    return SectionCard(
      title: t('costTitle'),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(t('costHint')),
        // Same transparency wrapper the AI and accessibility sections use: a
        // bare tile under SectionCard's decorated surface loses its ink and
        // trips the framework's ListTile assert.
        _mt(SwitchListTile(
          key: const Key('settings.costEstimation'),
          contentPadding: EdgeInsets.zero,
          value: settings.costEstimationOn,
          title: Text(t('costSwitch')),
          subtitle: Text(t('costSwitchSub')),
          onChanged: (v) =>
              _saveSetting('costEstimationEnabled', {'costEstimationEnabled': v}),
        )),
        const SizedBox(height: 6),
        TextFormField(
          initialValue: settings.costCurrency,
          decoration: InputDecoration(label: fieldLabel(t('costCurrency')), isDense: true),
          onFieldSubmitted: (value) => _saveSetting('costCurrency', {'costCurrency': value.trim()}),
        ),
        const SizedBox(height: 10),
        field(t('costPaper'), 'paperCostPerSheet', settings.paperCostPerSheet),
        field(t('costPage'), 'pageCost', settings.pageCost),
        field(t('costColor'), 'colorSurchargePerPage', settings.colorSurchargePerPage),
        field(t('costToner'), 'tonerCostPerPercent', settings.tonerCostPerPercent),
        if (settings.paperCostByType.isNotEmpty) ...[
          const SizedBox(height: 6),
          Text(t('costPerTypeTitle'), style: const TextStyle(fontWeight: FontWeight.w700)),
          const SizedBox(height: 8),
          for (final entry in settings.paperCostByType.entries)
            typePrice(entry.key, entry.value),
        ],
        const SizedBox(height: 6),
        Row(children: [
          Expanded(
            child: TextFormField(
              key: const Key('settings.costTypeName'),
              controller: _costTypeName,
              decoration: InputDecoration(label: fieldLabel(t('costTypeName')), isDense: true),
            ),
          ),
          const SizedBox(width: 8),
          SizedBox(
            width: 110,
            child: TextFormField(
              key: const Key('settings.costTypePrice'),
              controller: _costTypePrice,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: InputDecoration(label: fieldLabel(t('costPerTypePrice')), isDense: true),
            ),
          ),
          const SizedBox(width: 4),
          IconButton(
            key: const Key('settings.costTypeAdd'),
            tooltip: t('costTypeAdd'),
            icon: const Icon(Icons.add),
            onPressed: _addPaperCostType,
          ),
        ]),
      ]),
    );
  }

  /// Row 18.1: the per-type prices are one setting, so every change saves the
  /// whole map. A type the user removes is removed, not set to zero.
  Future<void> _savePaperCost(String type, double price) {
    final next = Map<String, double>.from(widget.bridge.settings.paperCostByType);
    next[type] = price;
    return _saveSetting('paperCostByType', {'paperCostByType': next});
  }

  Future<void> _removePaperCost(String type) {
    final next = Map<String, double>.from(widget.bridge.settings.paperCostByType)
      ..remove(type);
    return _saveSetting('paperCostByType', {'paperCostByType': next});
  }

  Future<void> _addPaperCostType() async {
    final type = _costTypeName.text.trim();
    final price = double.tryParse(_costTypePrice.text.trim());
    if (type.isEmpty || price == null || price < 0) return;
    _costTypeName.clear();
    _costTypePrice.clear();
    await _savePaperCost(type, price);
  }

  /// Rows 42 and 75: the suggestions switch the queue panel reads, and the
  /// contrast check over the pairs the app draws text on.
  Widget _buildA11ySection(BuildContext context, AppSettingsVm settings) {
    return AccessibilitySection(
      lang: Localizations.localeOf(context).languageCode,
      suggestionsEnabled: settings.suggestionsEnabled,
      onSuggestionsChanged: (v) async {
        await _saveSetting('suggestionsEnabled', {'suggestionsEnabled': v});
        final failed = _settingsError;
        if (failed != null) throw StateError(failed);
      },
    );
  }

  Widget _buildBehaviorSection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
  ) {
    return StaggeredEntrance(
      index: 5,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsGroupBehavior,
        child: Column(
          children: [
            _toggleRow(
              busyKey: 'useLastSettings',
              title: l10n.settingsUseLastSettings,
              subtitle: l10n.settingsUseLastSettingsSub,
              value: settings.useLastSettings,
              onChanged: (v) => _saveSetting('useLastSettings', {'useLastSettings': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'saveRecentFiles',
              title: l10n.settingsSaveRecentFiles,
              subtitle: l10n.settingsSaveRecentFilesSub,
              value: settings.saveRecentFiles,
              onChanged: (v) => _saveSetting('saveRecentFiles', {'saveRecentFiles': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'foregroundFriendlyTasks',
              title: l10n.settingsForegroundTasks,
              subtitle: l10n.settingsForegroundTasksSub,
              value: settings.foregroundFriendlyTasks,
              onChanged: (v) =>
                  _saveSetting('foregroundFriendlyTasks', {'foregroundFriendlyTasks': v}),
            ),
            _divider(),
            _hostToggleRow(
              busyKey: 'privacyLogEnabled',
              title: l10n.settingsPrivacyLog,
              subtitle: l10n.settingsPrivacyLogSub,
              value: settings.privacyLogEnabled,
              onChanged: (v) => _saveSetting('privacyLogEnabled', {'privacyLogEnabled': v}),
            ),
            _divider(),
            _toggleRow(
              busyKey: 'securityLockEnabled',
              title: l10n.settingsSecurityLock,
              subtitle: l10n.settingsSecurityLockSub,
              value: settings.securityLockEnabled,
              onChanged: (v) => _saveSetting('securityLockEnabled', {'securityLockEnabled': v}),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildAiSection(
    BuildContext context,
    AppLocalizations l10n,
    AppSettingsVm settings,
    String lang,
  ) {
    final keyStatus = _keyStatus;
    return StaggeredEntrance(
      index: 6,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsGroupAi,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // The question screen exists only while a cloud key is saved.
            if (keyStatus?.hasKey == true) ...[
              _mt(
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  leading: Container(
                    padding: const EdgeInsets.all(8),
                    decoration: BoxDecoration(
                      color: TolbaColors.primary.withValues(alpha: 0.1),
                      borderRadius: BorderRadius.circular(10),
                    ),
                    child: const Icon(
                      Icons.chat_bubble_outline_rounded,
                      color: TolbaColors.primary,
                      size: TolbaSizes.iconMd,
                    ),
                  ),
                  title: Text(l10n.settingsAiAssistantTile,
                      style: const TextStyle(fontWeight: FontWeight.w800)),
                  subtitle: Text(l10n.aiSubtitle, style: const TextStyle(fontSize: 12)),
                  trailing: Icon(_forwardChevron(context), size: 20),
                  onTap: () => widget.setSection(AppSection.aiAssistant),
                ),
              ),
              _divider(),
            ],
            _mt(
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: Text(l10n.settingsAiEngine,
                    style: const TextStyle(fontWeight: FontWeight.w800)),
                subtitle: Text(l10n.settingsAiEngineSub, style: const TextStyle(fontSize: 12)),
                // Bounded width: an unbounded trailing used the whole tile on a narrow screen.
                trailing: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 140),
                  child: DropdownButton<String>(
                  isExpanded: true,
                  // No silent default: until the user picks a provider the
                  // dropdown shows a hint and saving a key is refused.
                  value: _providers.contains(settings.aiProvider) ? settings.aiProvider : null,
                  hint: Text(bs(lang, 'provider.choose'),
                      style: const TextStyle(fontSize: 13)),
                  underline: const SizedBox(),
                  onChanged: (value) {
                    if (value != null) widget.bridge.updateAiProvider(value);
                  },
                  items: _providers
                      .map((e) => DropdownMenuItem(
                            value: e,
                            child: Text(e.toUpperCase(),
                                style: const TextStyle(
                                    fontSize: 13, fontWeight: FontWeight.bold)),
                          ))
                      .toList(growable: false),
                  ),
                ),
              ),
            ),
            _mt(
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                value: settings.aiEnabled,
                onChanged: (value) =>
                    widget.bridge.saveAppSettings({'aiEnabled': value}),
                title: Text(sc(lang, 'aiEnableTitle'),
                    style: const TextStyle(fontWeight: FontWeight.w800)),
                subtitle: Text(sc(lang, 'aiEnableSub'),
                    style: const TextStyle(fontSize: 12)),
              ),
            ),
            _divider(),
            const SizedBox(height: 8),
            Text(l10n.apiKeyTitle, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 2),
            Text(l10n.apiKeySubtitle,
                style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary)),
            const SizedBox(height: 12),
            _buildKeyStatusCard(context, l10n, keyStatus),
            const SizedBox(height: 12),
            _buildConsentRow(context, lang),
            TextField(
              controller: _keyField,
              obscureText: true,
              enabled: !_savingKey,
              // An API key is a secret like the PIN: keep it out of the keyboard learning store and
              // out of autofill, not only out of plain sight.
              autocorrect: false,
              enableSuggestions: false,
              enableIMEPersonalizedLearning: false,
              autofillHints: const <String>[],
              decoration: InputDecoration(
                hintText: sc(lang, 'aiKeyFieldHint'),
                prefixIcon: const Icon(Icons.key_rounded, size: 20),
                isDense: true,
              ),
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: PremiumButton(
                    onPressed: _savingKey ? null : _saveKey,
                    label: _savingKey ? l10n.genericLoading : l10n.saveKey,
                    icon: Icons.save_rounded,
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: _buildClearKeyButton(context, l10n, keyStatus),
                ),
              ],
            ),
            if (_keyFeedback != null) ...[
              const SizedBox(height: 12),
              InlineBanner(variant: InlineBannerVariant.info, message: _keyFeedback!),
            ],
            const SizedBox(height: 16),
            _buildAiHealthCard(context, l10n),
          ],
        ),
      ),
    );
  }

  /// Shows only when a provider is chosen and the stored consent does not cover
  /// the current wording, so nobody is told "consent is required" with no way to
  /// give it from here.
  Widget _buildConsentRow(BuildContext context, String lang) {
    final consent = _consent;
    if (consent == null || !consent.available) return const SizedBox.shrink();
    final provider = widget.bridge.settings.aiProvider;
    if (provider.isEmpty) return const SizedBox.shrink();
    // Nothing granted yet is the key flow's job to ask for; this row is only for a
    // record that exists and no longer covers what will be sent.
    if (consent.acceptedVersion <= 0) return const SizedBox.shrink();
    if (consent.coversProvider(provider)) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          InlineBanner(
            variant: InlineBannerVariant.warning,
            message: sc(lang, 'consentNeedsUpdate'),
          ),
          const SizedBox(height: 8),
          OutlinedButton(
            onPressed: () async {
              final message = await _ensureCloudConsent(lang);
              await _refreshConsent();
              if (!mounted) return;
              setState(() => _keyFeedback = message);
            },
            child: Text(sc(lang, 'consentReview')),
          ),
        ],
      ),
    );
  }

  Widget _buildKeyStatusCard(
    BuildContext context,
    AppLocalizations l10n,
    AiKeyStatusResult? keyStatus,
  ) {
    if (_loadingKeyStatus) {
      return const Row(
        children: [
          SkeletonBox(width: 90, height: 18),
          SizedBox(width: 10),
          SkeletonBox(width: 160, height: 14),
        ],
      );
    }
    if (keyStatus == null || !keyStatus.available) {
      return InlineBanner(
        variant: InlineBannerVariant.warning,
        message: l10n.bridgeFeatureUnavailable,
      );
    }
    if (!keyStatus.ok) {
      return InlineBanner(
        variant: InlineBannerVariant.warning,
        message: _opErrorText(keyStatus.error, keyStatus.message, true),
      );
    }
    final lang = Localizations.localeOf(context).languageCode;
    final unreadable = keyStatus.unreadable;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            StatusBadge(
              label: unreadable
                  ? sc(lang, 'keyUnreadable')
                  : (keyStatus.hasKey ? l10n.keyStatusSet : l10n.keyStatusMissing),
              variant: unreadable
                  ? StatusBadgeVariant.warning
                  : (keyStatus.hasKey ? StatusBadgeVariant.ok : StatusBadgeVariant.unknown),
            ),
            if (keyStatus.providerId.isNotEmpty) ...[
              const SizedBox(width: 8),
              Text(
                keyStatus.providerId.toUpperCase(),
                style: const TextStyle(fontSize: 11, fontWeight: FontWeight.w700),
              ),
            ],
          ],
        ),
        if (unreadable) ...[
          const SizedBox(height: 8),
          Text(sc(lang, 'keyUnreadableHint'), style: const TextStyle(fontSize: 12)),
        ],
        if (keyStatus.hasKey && keyStatus.maskedPreview.isNotEmpty) ...[
          const SizedBox(height: 10),
          InfoTile(
            label: sc(Localizations.localeOf(context).languageCode, 'aiCurrentKey'),
            value: keyStatus.maskedPreview,
            mono: true,
          ),
        ],
      ],
    );
  }

  Widget _buildClearKeyButton(BuildContext context, AppLocalizations l10n, AiKeyStatusResult? keyStatus) {
    // An unreadable key is still something to clear: that is the only way the
    // user can get back to a store they can write to.
    final canClear =
        ((keyStatus?.hasKey ?? false) || (keyStatus?.unreadable ?? false)) && !_clearingKey;
    return OutlinedButton(
      style: OutlinedButton.styleFrom(
        // 50.75: the brand red reads 3.60 on the light surface, under the 4.5
        // floor a button label needs. The scheme's error is the measured one.
        foregroundColor: Theme.of(context).colorScheme.error,
        side: BorderSide(
            color: Theme.of(context).colorScheme.error.withValues(alpha: 0.5)),
        minimumSize: const Size(0, TolbaSizes.buttonH),
      ),
      onPressed: canClear ? _clearKey : null,
      child: Text(
        _clearingKey ? l10n.genericLoading : l10n.clearKey,
        style: const TextStyle(fontWeight: FontWeight.w800),
      ),
    );
  }

  Widget _buildAiHealthCard(BuildContext context, AppLocalizations l10n) {
    final health = _health;
    final lang = Localizations.localeOf(context).languageCode;
    Widget statusLine;
    if (_checkingHealth && health == null) {
      statusLine = Text(l10n.aiHealthChecking, style: const TextStyle(fontSize: 12));
    } else if (health == null) {
      statusLine = Text(l10n.aiHealthNotChecked,
          style: TextStyle(color: Theme.of(context).colorScheme.outline, fontSize: 12));
    } else if (health.available) {
      statusLine = Text(
        l10n.aiHealthReady(
          isolateValue(health.providerId.isEmpty ? 'AI' : health.providerId.toUpperCase()),
        ),
        style: TextStyle(
          color: TolbaColors.positiveTextOf(context),
          fontWeight: FontWeight.w800,
          fontSize: 12,
        ),
      );
    } else {
      statusLine = Text(
        l10n.aiHealthUnavailable(isolateValue(health.reason.isEmpty ? l10n.aiUnknownReason : health.reason)),
        style: TextStyle(
          color: Theme.of(context).colorScheme.error,
          fontWeight: FontWeight.w700,
          fontSize: 12,
        ),
      );
    }
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(TolbaSpacing.md),
      decoration: BoxDecoration(
        color: context.tolbaEx.surfaceAlt,
        borderRadius: BorderRadius.circular(TolbaRadius.md),
        border: Border.all(color: context.tolbaEx.hairline),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(child: statusLine),
              // Flexible: the action label wraps rather than pushing the row past the card.
              Flexible(
                child: TextButton(
                  onPressed: _checkingHealth ? null : _runHealthCheck,
                  child: Text(
                    _checkingHealth ? l10n.aiHealthChecking : l10n.aiHealthCheckAction,
                    textAlign: TextAlign.center,
                    style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 12),
                  ),
                ),
              ),
            ],
          ),
          if (health != null) ...[
            const SizedBox(height: 6),
            _healthRow(sc(lang, 'aiStateEnabled'), health.enabled),
            _healthRow(sc(lang, 'aiStateOptedIn'), health.optedIn),
            _healthRow(sc(lang, 'aiStateHealthy'), health.healthy),
            _healthRow(sc(lang, 'aiStateReady'), health.available),
          ],
        ],
      ),
    );
  }

  Widget _healthRow(String label, bool value) {
    final lang = Localizations.localeOf(context).languageCode;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 2),
      child: Row(
        children: [
          Expanded(child: Text(label, style: const TextStyle(fontSize: 12))),
          StatusBadge(
            label: value ? sc(lang, 'yes') : sc(lang, 'no'),
            variant: value ? StatusBadgeVariant.ok : StatusBadgeVariant.unknown,
            dense: true,
          ),
        ],
      ),
    );
  }

  Widget _buildDataSection(BuildContext context, AppLocalizations l10n, String lang) {
    final web = widget.bridge.webService;
    return StaggeredEntrance(
      index: 7,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: sc(lang, 'settingsGroupData'),
        subtitle: sc(lang, 'dataSectionSub'),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            JobRetentionCard(
              settings: widget.bridge.settings,
              languageCode: lang,
              onSave: widget.bridge.saveJobRetention,
            ),
            const SizedBox(height: 12),
            Text(l10n.exportTitle, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(sc(lang, 'dataExportSub'),
                style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary)),
            const SizedBox(height: 8),
            _exportRow(
              context,
              l10n.exportKindPrintersJson,
              Icons.category_rounded,
              () => _exportData('printersJson'),
            ),
            _exportRow(
              context,
              l10n.exportKindJobsCsv,
              Icons.table_chart_rounded,
              () => _exportData('jobsCsv'),
            ),
            _exportRow(
              context,
              l10n.exportKindJobsJson,
              Icons.data_object_rounded,
              () => _exportData('jobsJson'),
            ),
            _exportRow(
              context,
              l10n.exportKindJobsHtml,
              Icons.description_rounded,
              () => _exportData('jobsHtml'),
            ),
            _exportRow(
              context,
              l10n.exportKindBackup,
              Icons.backup_rounded,
              () => _exportData('backup'),
            ),
            _exportRow(
              context,
              sc(lang, 'exportKindSettings'),
              Icons.tune_rounded,
              () => _exportData('settingsJson'),
            ),
            _exportRow(
              context,
              sc(lang, 'exportKindProfiles'),
              Icons.print_rounded,
              () => _exportData('profilesJson'),
            ),
            Padding(
              padding: const EdgeInsets.only(top: 4),
              child: Text(
                sc(lang, 'exportNoSecretsNote'),
                key: const Key('export-no-secrets-note'),
                style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary),
              ),
            ),
            if (_lastExportPath != null) ...[
              const SizedBox(height: 8),
              InfoTile(
                label: sc(lang, 'savedPathLabel'),
                value: _lastExportPath!,
                mono: true,
                onCopy: () {
                  Clipboard.setData(ClipboardData(text: _lastExportPath!));
                  ScaffoldMessenger.of(context)
                    ..hideCurrentSnackBar()
                    ..showSnackBar(SnackBar(content: Text(l10n.genericCopied)));
                },
                copyTooltip: l10n.genericCopy,
              ),
            ],
            _divider(),
            Text(l10n.importTitle, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(sc(lang, 'dataImportSub'),
                style: TextStyle(
                    color: Theme.of(context).colorScheme.outline,
                    fontSize: TolbaType.secondary)),
            const SizedBox(height: 8),
            _exportRow(
              context,
              l10n.exportKindPrintersJson,
              Icons.upload_file_rounded,
              () => _importData('printersJson'),
            ),
            _exportRow(
              context,
              l10n.exportKindBackup,
              Icons.restore_rounded,
              () => _importData('backup'),
            ),
            _exportRow(
              context,
              sc(lang, 'importKindSettings'),
              Icons.settings_backup_restore_rounded,
              () => _importData('settingsJson'),
            ),
            if (_dataError != null) ...[
              const SizedBox(height: 10),
              InlineBanner(variant: InlineBannerVariant.critical, message: _dataError!),
            ],
            _divider(),
            _buildWebSubsection(context, l10n, lang, web),
          ],
        ),
      ),
    );
  }

  Widget _exportRow(BuildContext context, String label, IconData icon, VoidCallback onTap) {
    final busy = _busyTransfer;
    return _mt(
      ListTile(
        contentPadding: EdgeInsets.zero,
        dense: true,
        leading: Icon(icon, color: TolbaColors.primary, size: TolbaSizes.iconMd),
        title: Text(label, style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
        trailing: busy
            ? const SizedBox(
                width: 16,
                height: 16,
                child: CircularProgressIndicator(strokeWidth: 2),
              )
            : Icon(_forwardChevron(context), size: 18),
        onTap: busy ? null : onTap,
      ),
    );
  }

  Widget _buildWebSubsection(
    BuildContext context,
    AppLocalizations l10n,
    String lang,
    WebServiceVm web,
  ) {
    final running = web.running;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(l10n.webServiceTitle, style: Theme.of(context).textTheme.titleMedium),
        const SizedBox(height: 8),
        _mt(
          SwitchListTile.adaptive(
            contentPadding: EdgeInsets.zero,
            value: web.enabled,
            onChanged: _busyWeb ? null : _toggleWeb,
            title: Text(l10n.webRunning, style: const TextStyle(fontWeight: FontWeight.w800)),
            subtitle: Text(
              running ? l10n.webStateRunning : l10n.webStateStopped,
              style: TextStyle(
                fontSize: 12,
                color: running ? TolbaColors.success : Theme.of(context).colorScheme.outline,
                fontWeight: FontWeight.w700,
              ),
            ),
          ),
        ),
        // The service is plain HTTP: said next to the switch that turns it on.
        // The same sentence the web-service screen draws through InlineBanner, and it is Arabic with
        // HTTP, HTTPS and Wi-Fi inside it: a plain Text left it unisolated, which is the defect the
        // sweep exists to stop. This file was not in the sweep; a test finding it is how the 32nd site
        // turned up after 31 were found by reading.
        BidiText(l10n.webHttpWarning,
            key: const Key('web-http-warning-settings'),
            style: TextStyle(color: Theme.of(context).colorScheme.error, fontSize: TolbaType.caption)),
        const SizedBox(height: 6),
        if (web.url.isNotEmpty)
          InfoTile(label: l10n.webUrlLabel, value: web.url, mono: true),
        if (web.port != null) ...[
          const SizedBox(height: 6),
          InfoTile(label: l10n.webPortLabel, value: '${web.port}', mono: true),
        ],
        const SizedBox(height: 6),
        Text(l10n.webPairingHint,
            style: TextStyle(
                color: Theme.of(context).colorScheme.outline,
                fontSize: TolbaType.caption)),
        const SizedBox(height: 8),
        WebPortCard(
          settings: widget.bridge.settings,
          runningPort: web.port,
          languageCode: lang,
          onSave: (port) => widget.bridge.saveRuntimeSettings(localWebServicePort: port),
        ),
        _hostToggleRow(
          busyKey: 'localWebServicePairingRequired',
          title: sc(lang, 'webPairingTitle'),
          subtitle: sc(lang, 'webPairingSub'),
          value: widget.bridge.settings.localWebServicePairingRequired,
          onChanged: (v) => _saveRuntime('localWebServicePairingRequired', pairing: v),
        ),
        const SizedBox(height: 8),
        _mt(
          ListTile(
            contentPadding: EdgeInsets.zero,
            dense: true,
            leading: const Icon(Icons.language_rounded, color: TolbaColors.primary, size: TolbaSizes.iconMd),
            title: Text(l10n.settingsWebServiceTile,
                style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
            subtitle: Text(sc(lang, 'webManageHint'), style: const TextStyle(fontSize: 12)),
            trailing: _busyWeb
                ? const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : Icon(_forwardChevron(context), size: 18),
            onTap: () => widget.setSection(AppSection.webService),
          ),
        ),
      ],
    );
  }

  Widget _buildToolsSection(BuildContext context, AppLocalizations l10n) {
    return StaggeredEntrance(
      index: 8,
      // No entrance on this list: the fade kept a fully transparent card in the tree taking taps for up to
      // 300 ms, and the slide moved the touchable rect and the semantics bounds with the paint.
      enabled: false,
      child: SectionCard(
        title: l10n.settingsGroupTools,
        child: Column(
          children: [
            _navTile(context, Icons.bookmark_border_rounded, l10n.settingsSavedPrinters,
                () => widget.setSection(AppSection.savedPrinters)),
            _divider(),
            _navTile(context, Icons.history_rounded, l10n.settingsPrintHistory,
                () => widget.setSection(AppSection.jobHistory)),
            _divider(),
            _navTile(context, Icons.health_and_safety_outlined, l10n.settingsDiagnosticsTile,
                () => widget.setSection(AppSection.diagnostics)),
            _divider(),
            // Compact phones have no secondary-destinations panel (>=600px
            // only). The question screen is listed only while a cloud key is
            // saved.
            if (_keyStatus?.hasKey == true) ...[
              _navTile(context, Icons.chat_bubble_outline_rounded,
                  bs(Localizations.localeOf(context).languageCode, 'ask.tile'),
                  () => widget.setSection(AppSection.aiAssistant)),
              _divider(),
            ],
            _navTile(context, Icons.lightbulb_outline_rounded,
                bs(Localizations.localeOf(context).languageCode, 'saved.title'),
                () => Navigator.of(context).push(MaterialPageRoute<void>(
                    builder: (_) => SavedSuggestionsScreen(bridge: widget.bridge)))),
            _divider(),
            _navTile(context, Icons.psychology_alt_outlined,
                bs(Localizations.localeOf(context).languageCode, 'memory.title'),
                () => Navigator.of(context).push(MaterialPageRoute<void>(
                    builder: (_) => MemoryScreen(bridge: widget.bridge)))),
            _divider(),
            if (Localizations.localeOf(context).languageCode == 'ar') ...[
              _navTile(context, Icons.translate_rounded,
                  bs('ar', 'dialect.title'), () => _pickDialect(context)),
              _divider(),
            ],
            _navTile(context, Icons.pin_outlined, 'الأرقام',
                () => _pickNumerals(context),
                key: const Key('settings-numerals-tile')),
            _divider(),
            _navTile(context, Icons.help_outline_rounded, l10n.settingsHelpTile,
                () => widget.setSection(AppSection.help)),
            _divider(),
            _mt(
              ListTile(
                contentPadding: EdgeInsets.zero,
                leading: Container(
                  padding: const EdgeInsets.all(8),
                  decoration: BoxDecoration(
                    color: TolbaColors.primary.withValues(alpha: 0.1),
                    borderRadius: BorderRadius.circular(10),
                  ),
                  child: const Icon(Icons.slideshow_rounded,
                      color: TolbaColors.primary, size: TolbaSizes.iconMd),
                ),
                title: Text(l10n.settingsOnboardingTile,
                    style: const TextStyle(fontWeight: FontWeight.w700)),
                subtitle: Text(l10n.settingsOnboardingTileSub, style: const TextStyle(fontSize: 12)),
                trailing: TextButton(
                  onPressed: widget.onReplayOnboarding,
                  child: Text(l10n.settingsReplayOnboarding,
                      style: const TextStyle(fontWeight: FontWeight.w800)),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _navTile(BuildContext context, IconData icon, String title, VoidCallback onTap,
      {Key? key}) {
    return _mt(
      ListTile(
        key: key,
        contentPadding: EdgeInsets.zero,
        leading: Container(
          padding: const EdgeInsets.all(8),
          decoration: BoxDecoration(
            color: TolbaColors.primary.withValues(alpha: 0.1),
            borderRadius: BorderRadius.circular(10),
          ),
          child: Icon(icon, color: TolbaColors.primary, size: TolbaSizes.iconMd),
        ),
        title: Text(title, style: const TextStyle(fontWeight: FontWeight.w700)),
        trailing: Icon(_forwardChevron(context), size: 20),
        onTap: onTap,
      ),
    );
  }

  /// Transparent Material so tiles keep their ink inside SectionCard's
  /// decorated surface.
  Widget _mt(Widget child) => Material(type: MaterialType.transparency, child: child);

  Widget _buildFooter(BuildContext context, AppLocalizations l10n) {
    return Column(
      children: [
        Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: TolbaColors.primary.withValues(alpha: 0.1),
            shape: BoxShape.circle,
          ),
          child: const Icon(Icons.verified_rounded, color: TolbaColors.primary, size: 32),
        ),
        const SizedBox(height: 12),
        const Text(
          'TolbaPrint Premium',
          style: TextStyle(fontWeight: FontWeight.w900, fontSize: 18, letterSpacing: 0.5),
        ),
        Text(
          widget.bridge.appVersion.isNotEmpty
              ? l10n.settingsVersionLine(widget.bridge.appVersion)
              : l10n.settingsVersionPlain,
          style: TextStyle(
            color: Theme.of(context).colorScheme.outline,
            fontSize: TolbaType.secondary,
            fontWeight: FontWeight.bold,
          ),
        ),
      ],
    );
  }
}

// ---------------------------------------------------------------------------
// Cluster-local helpers (settings screen file scope)
// ---------------------------------------------------------------------------

/// Direction-aware "open/forward" chevron: reading-end side in both LTR and
/// RTL (replaces the old hardcoded chevron_left).
IconData _forwardChevron(BuildContext context) =>
    Directionality.of(context) == TextDirection.rtl
        ? Icons.chevron_left_rounded
        : Icons.chevron_right_rounded;

/// Cluster-local bilingual copy for keys that no ARB entry covers. 'ar' is the
/// primary UX language; 'en' stays coherent. Never user data — UI copy only.
const Map<String, Map<String, String>> _clusterStrings = {
  'settingsGroupLanguage': {'ar': 'اللغة', 'en': 'Language'},
  'fingerprintTitle': {'ar': 'بصمة متقدمة', 'en': 'Advanced fingerprint'},
  'fingerprintSub': {
    'ar': 'تحليل أعمق لنقاط الاتصال',
    'en': 'Deeper analysis of connection points',
  },
  'webPairingTitle': {'ar': 'طلب الاقتران/الجلسة', 'en': 'Require pairing/session'},
  'webPairingSub': {
    'ar': 'موصى به عند الوصول من الهاتف أو أي جهاز على الشبكة المحلية.',
    'en': 'Recommended when reaching it from a phone or any device on the local network.',
  },
  'hostNotReported': {
    'ar': 'هذا الإصدار لا يُبلِغ عن هذا الإعداد، فلا يمكن تغييره هنا.',
    'en': 'This build does not report this setting, so it cannot be changed here.',
  },
  'runtimeNotStored': {
    'ar': 'لم يحفظ التطبيق هذا التغيير. القيمة المعروضة هي المخزَّنة.',
    'en': 'The app did not keep that change. The value shown is the stored one.',
  },
  'runtimeFailed': {'ar': 'تعذّر الحفظ.', 'en': 'Could not save.'},
  'langArabic': {'ar': 'العربية', 'en': 'Arabic'},
  'langSystem': {'ar': 'حسب النظام', 'en': 'System'},
  'langEnglish': {'ar': 'English', 'en': 'English'},
  'langCurrent': {'ar': 'اللغة الحالية', 'en': 'Current language'},
  'langAppliesLive': {
    'ar': 'تُطبَّق فورًا دون إعادة تشغيل التطبيق.',
    'en': 'Applies immediately — no restart needed.',
  },
  'modeSimple': {'ar': 'مبسط', 'en': 'Simple'},
  'modeAdvanced': {'ar': 'متقدم', 'en': 'Advanced'},
  'settingsGroupData': {'ar': 'البيانات والنسخ الاحتياطي', 'en': 'Data & backup'},
  'dataSectionSub': {
    'ar': 'تصدير واستيراد بياناتك وخدمة الويب المحلية',
    'en': 'Export/import your data and the local web service',
  },
  'dataExportSub': {
    'ar': 'حفظ نسخة حقيقية من طابعاتك أو مهامك إلى ملف',
    'en': 'Write a real copy of your printers or jobs to a file',
  },
  'dataImportSub': {
    'ar': 'استعادة الطابعات أو النسخة الاحتياطية الكاملة — يُسأل التأكيد أولًا',
    'en': 'Restore printers or a full backup — confirmation is asked first',
  },
  'importSettingsDone': {'ar': 'تم استيراد الإعدادات. بقيت كلمات المرور والمفاتيح المخزَّنة كما هي.', 'en': 'Settings imported. Stored passwords and keys were left as they are.'},
  'importKindSettings': {'ar': 'ملف إعدادات', 'en': 'Settings file'},
  'exportKindSettings': {'ar': 'الإعدادات فقط', 'en': 'Settings only'},
  'exportKindProfiles': {'ar': 'ملفات الطابعات فقط', 'en': 'Printer profiles only'},
  'exportNoSecretsNote': {
    'ar': 'لا تُكتب كلمات المرور ولا المفاتيح في أي ملف. إذا وُجد سرٌّ في المحتوى يُرفض التصدير ولا يُكتب شيء.',
    'en': 'Passwords and keys are never written to a file. If a secret is found in the content, the export is refused and nothing is written.',
  },
  'importConfirmBody': {
    'ar': 'سيتم دمج بيانات الملف مع بياناتك الحالية عبر النواة.',
    'en': 'File data will be merged into your current data by the core.',
  },
  'defaultPrinterTitle': {'ar': 'الطابعة الافتراضية', 'en': 'Default printer'},
  'defaultPrinterNone': {'ar': 'لم تُحدَّد طابعة افتراضية', 'en': 'No default printer set'},
  'defaultPrinterFailed': {'ar': 'تعذر حفظ الطابعة الافتراضية', 'en': 'Could not save the default printer'},
  'saveFailed': {'ar': 'تعذر حفظ الإعدادات', 'en': 'Could not save the settings'},
  'savedPathLabel': {'ar': 'مسار الملف', 'en': 'File path'},
  'aiKeyFieldHint': {'ar': 'الصق مفتاح المزود هنا', 'en': 'Paste your provider key here'},
  'aiEnableTitle': {'ar': 'تشغيل الذكاء الاصطناعي', 'en': 'Turn on AI'},
  'aiEnableSub': {
    'ar': 'يسمح للمساعد بإرسال سؤالك وبيانات الطابعة إلى المزود الذي اخترته.',
    'en': 'Lets the assistant send your question and the printer details to the provider you chose.',
  },
  'keyUnreadable': {'ar': 'المفتاح غير قابل للقراءة', 'en': 'Key unreadable'},
  'keyUnreadableHint': {
    'ar': 'تعذر فتح التخزين المشفّر لهذا المفتاح، غالبًا بعد استعادة نسخة أو إعادة تعيين النظام. امسح المفتاح وأدخله مرة أخرى.',
    'en': 'The encrypted store for this key could not be opened, usually after a restore or a system reset. Clear the key and enter it again.',
  },
  'consentNeedsUpdate': {
    'ar': 'الموافقة على هذا المزود ناقصة أو قديمة. راجع ما يُرسل قبل استخدام المساعد أو الفحص.',
    'en': 'Consent for this provider is missing or out of date. Review what is sent before using the assistant or a check.',
  },
  'consentReview': {'ar': 'مراجعة الموافقة', 'en': 'Review consent'},
  'aiCurrentKey': {'ar': 'المفتاح الحالي', 'en': 'Current key'},
  'clearKeyConfirmBody': {
    'ar': 'سيتم مسح المفتاح المخزن في النواة، ويتوقف الشرح الذكي حتى تضيف مفتاحًا جديدًا.',
    'en': 'The key stored in the core will be wiped; smart explanations stop until you add a new one.',
  },
  'aiStateEnabled': {'ar': 'تفعيل الذكاء الاصطناعي', 'en': 'AI enabled'},
  'aiStateOptedIn': {'ar': 'الموافقة على استخدام المزود', 'en': 'Provider opted in'},
  'aiStateHealthy': {'ar': 'صحة الاتصال بالمزود', 'en': 'Provider health'},
  'aiStateReady': {'ar': 'جاهز للاستخدام', 'en': 'Ready to use'},
  'yes': {'ar': 'نعم', 'en': 'Yes'},
  'no': {'ar': 'لا', 'en': 'No'},
  'snmpCommunityLabel': {'ar': 'مجتمع SNMP', 'en': 'SNMP community'},
  'snmpCommunityHint': {
    'ar': 'يُحفظ عبر الإعدادات الحقيقية عند التأكيد',
    'en': 'Saved through the real settings on confirm',
  },
  'savingLabel': {'ar': 'جارٍ الحفظ…', 'en': 'Saving…'},
  'webManageHint': {
    'ar': 'التحكم الكامل من قسم كونسول الويب.',
    'en': 'Full controls live in the Web Console section.',
  },
  'wifiDirectTitle': {'ar': 'فحص Wi-Fi Direct', 'en': 'Wi-Fi Direct scan'},
  'wifiDirectSub': {
    'ar': 'يكتشف الأجهزة القريبة عبر Wi-Fi Direct (يتطلب أذونات الموقع والأجهزة القريبة).',
    'en': 'Discovers nearby Wi-Fi Direct peers (needs location and nearby-devices permissions).',
  },
  'btDiscoveryTitle': {'ar': 'فحص Bluetooth', 'en': 'Bluetooth scan'},
  'btDiscoverySub': {
    'ar': 'يظهر الطابعات المقترنة عبر Bluetooth ضمن نتائج الفحص.',
    'en': 'Surfaces bonded Bluetooth printers in scan results.',
  },
  'usbDiscoveryTitle': {'ar': 'فحص USB', 'en': 'USB scan'},
  'usbDiscoverySub': {
    'ar': 'يكتشف الطابعات الموصولة بكابل OTG فور توصيلها ثم أعد الفحص.',
    'en': 'Detects printers connected via an OTG cable — connect, then scan again.',
  },
  'nfcDiscoveryTitle': {'ar': 'NFC (جاهزية الوسم)', 'en': 'NFC (tag readiness)'},
  'nfcDiscoverySub': {
    'ar': 'قناة جاهزية صادقة: NFC يُبلغ عن أقرب وسم ولا يفحص طابعات نشطة مثل الشبكة.',
    'en': 'Honest readiness channel: NFC reports tag support — it does not actively scan printers like the network does.',
  },
  'aiAssistantTile': {'ar': 'اسأل عن الطباعة', 'en': 'Ask about printing'},
  // Print cost section (was Arabic-only).
  'costTitle': {'ar': 'تكلفة الطباعة (اختيارية)', 'en': 'Print cost (optional)'},
  'costHint': {
    'ar': 'اترك الأسعار فارغة إذا لم ترد تقديرًا. لا يتم اختلاق تكلفة عند غيابها.',
    'en': 'Leave prices empty if you do not want an estimate. No cost is invented when they are missing.',
  },
  'costCurrency': {'ar': 'العملة', 'en': 'Currency'},
  'costPaper': {'ar': 'تكلفة الورقة', 'en': 'Cost per sheet'},
  'costPage': {'ar': 'تكلفة الصفحة', 'en': 'Cost per page'},
  'costColor': {'ar': 'إضافة الصفحة الملونة', 'en': 'Color page surcharge'},
  'costToner': {'ar': 'تكلفة كل 1% تونر مستهلك', 'en': 'Cost per 1% toner used'},
  'costSwitch': {'ar': 'تقدير التكلفة', 'en': 'Estimate print cost'},
  'costSwitchSub': {
    'ar': 'عند الإيقاف لا يُعرض أي تقدير حتى لو كانت الأسعار محفوظة.',
    'en': 'When off, no estimate is shown even if prices are saved.',
  },
  'costPerTypeTitle': {'ar': 'سعر الورقة حسب نوعها', 'en': 'Price per sheet by paper type'},
  'costPerTypePrice': {'ar': 'السعر', 'en': 'Price'},
  'costTypeName': {'ar': 'نوع الورق', 'en': 'Paper type'},
  'costTypeAdd': {'ar': 'إضافة نوع', 'en': 'Add type'},
  'costTypeRemove': {'ar': 'حذف النوع', 'en': 'Remove type'},
  // Transfer failures. A code we do not know says something honest and plain
  // rather than something honest and in English.
  'errTransferTimeout': {
    'ar': 'انتهت المهلة قبل أن يكتمل الطلب. أعد المحاولة.',
    'en': 'The request timed out before it finished. Try again.',
  },
  'errImportNoPicker': {
    'ar': 'لا يوجد تطبيق لاختيار الملفات على هذا الجهاز.',
    'en': 'There is no file picker on this device.',
  },
  'errImportBusy': {
    'ar': 'هناك استيراد قيد التنفيذ بالفعل. انتظر حتى ينتهي.',
    'en': 'An import is already running. Wait for it to finish.',
  },
  'errImportParse': {
    'ar': 'هذا الملف ليس ملف إعدادات صالحًا، ولم يتم استيراد شيء منه.',
    'en': 'That file is not a valid settings file, and nothing was imported from it.',
  },
  'errImportRead': {
    'ar': 'تعذّرت قراءة الملف الذي اخترته.',
    'en': 'The file you chose could not be read.',
  },
  'errTransferUnsupportedKind': {
    'ar': 'هذا النوع من الملفات غير مدعوم في هذه النسخة.',
    'en': 'This kind of file is not supported in this build.',
  },
  'errTransferRefused': {
    'ar': 'رُفض الطلب، ولم يتغيّر شيء.',
    'en': 'The request was refused, and nothing changed.',
  },
  'errTransferGeneric': {
    'ar': 'لم يكتمل الطلب، ولم يوضّح النظام السبب.',
    'en': 'The request did not complete, and the system did not say why.',
  },
};

/// Resolves a settings-cluster string for [languageCode] ('ar' fallback).
String sc(String languageCode, String key) =>
    _clusterStrings[key]?[languageCode] ?? _clusterStrings[key]?['ar'] ?? '';

/// One saved paper type and its price: the name, the price field and the
/// remove button, in one row that has to share a phone's width three ways.
class CostTypeRow extends StatelessWidget {
  const CostTypeRow({
    super.key,
    required this.type,
    required this.price,
    required this.priceLabel,
    required this.removeTooltip,
    required this.onPriceSubmitted,
    required this.onRemove,
  });

  final String type;
  final double price;
  final String priceLabel;
  final String removeTooltip;
  final ValueChanged<double> onPriceSubmitted;
  final VoidCallback onRemove;

  @override
  Widget build(BuildContext context) {
    final priceField = SizedBox(
      width: 120,
      child: TextFormField(
        initialValue: price == 0 ? '' : price.toString(),
        keyboardType: const TextInputType.numberWithOptions(decimal: true),
        decoration: InputDecoration(label: fieldLabel(priceLabel), isDense: true),
        onFieldSubmitted: (raw) {
          final parsed = double.tryParse(raw.trim());
          if (parsed == null || parsed < 0) return;
          onPriceSubmitted(parsed);
        },
      ),
    );
    final removeButton = IconButton(
      tooltip: removeTooltip,
      icon: const Icon(Icons.delete_outline),
      onPressed: onRemove,
    );

    // At a large text size three things cannot share a phone's width without
    // one of them losing its words, so the row becomes two lines: the name gets
    // the full width and the field keeps the width its label needs. Shrinking
    // the words to fit one line is not the answer.
    if (MediaQuery.textScalerOf(context).scale(1) > TolbaTextScale.settingsStackThreshold) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(type, maxLines: 2, overflow: TextOverflow.ellipsis),
          const SizedBox(height: 8),
          Row(children: [Expanded(child: priceField), removeButton]),
        ],
      );
    }

    // One line at normal text sizes: TextColumnRow keeps the name a floor and
    // lets the field give way instead of the name collapsing.
    return TextColumnRow(
      // 120 is what this row's field and button leave of a 360 phone, so the
      // name keeps exactly the room it had, now as a declared floor instead of
      // whatever happened to be left over.
      minTextWidth: 120,
      trailingGap: 12,
      trailingAxis: Axis.horizontal,
      text: Text(type, maxLines: 1, overflow: TextOverflow.ellipsis),
      trailing: [priceField, removeButton],
    );
  }
}
