import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import 'banner.dart';
import 'credentials_strings.dart';
import 'section_card.dart';
import 'field_label.dart';

/// Phase 2c: lets the user save the login a password-protected printer asks
/// for. The native layer encrypts it (Android Keystore) and the engine sends
/// HTTP Basic only over trusted TLS, never plain HTTP or unpinned self-signed
/// TLS. The saved password is never shown
/// again: the field stays empty and a "saved" state is displayed instead.
class PrinterCredentialsCard extends StatefulWidget {
  const PrinterCredentialsCard({super.key, required this.bridge, required this.printer});

  final TolbaBridge bridge;
  final PrinterSummaryVm printer;

  @override
  State<PrinterCredentialsCard> createState() => _PrinterCredentialsCardState();
}

class _PrinterCredentialsCardState extends State<PrinterCredentialsCard> {
  late final TextEditingController _user =
      TextEditingController(text: widget.printer.authUser);
  final TextEditingController _password = TextEditingController();
  bool _obscure = true;
  bool _busy = false;
  String? _error;
  String? _info;

  // Row 43.1 (accounting half). These two strings are not secrets and are not the secure-print PIN:
  // the PIN stays per job in memory, and the setup screen says the app does not save it.
  final TextEditingController _accountId = TextEditingController();
  final TextEditingController _accountingUser = TextEditingController();
  bool _accountingBusy = false;
  bool _accountingSaved = false;
  String? _accountingError;
  String? _accountingInfo;

  @override
  void initState() {
    super.initState();
    _loadAccounting();
  }

  @override
  void dispose() {
    _user.dispose();
    _password.dispose();
    _accountId.dispose();
    _accountingUser.dispose();
    super.dispose();
  }

  /// Loads the printer's saved accounting defaults. A host that has nothing saved answers with
  /// hasDefaults false and the fields stay empty; a host that does not answer at all leaves them
  /// empty too, and nothing claims a default exists.
  Future<void> _loadAccounting() async {
    try {
      final vm = await widget.bridge.loadPrinterAccounting(widget.printer.id);
      if (!mounted || vm == null || !vm.hasDefaults) return;
      setState(() {
        _accountingSaved = true;
        _accountId.text = vm.accountId ?? '';
        _accountingUser.text = vm.accountingUserId ?? '';
      });
    } catch (_) {
      // A host that cannot answer is the same as a printer with nothing saved, from here.
    }
  }

  /// Turns the host's refusal code into something the user can act on. An unknown code is shown as
  /// itself rather than swallowed: a silent failure would leave the user believing it was saved.
  String _accountingMessage(String code) {
    switch (code) {
      case 'ACCOUNT_ID_INVALID':
        return _ar ? 'رقم الحساب مش مقبول.' : 'That account id is not accepted.';
      case 'ACCOUNTING_USER_ID_INVALID':
        return _ar ? 'مستخدم المحاسبة مش مقبول.' : 'That accounting user id is not accepted.';
      case 'PRINTER_ID_BLANK':
        return _ar ? 'الطابعة مش معروفة.' : 'The printer is not known.';
      case 'STORE_UNAVAILABLE':
      case 'UNAVAILABLE':
        return _ar ? 'التخزين مش متاح دلوقتي.' : 'Storage is not available right now.';
      default:
        return _ar ? 'تعذر الحفظ ($code).' : 'Could not save ($code).';
    }
  }

  Future<void> _saveAccounting() async {
    if (_accountingBusy) return;
    final accountId = _accountId.text.trim();
    final accountingUserId = _accountingUser.text.trim();
    if (accountId.isEmpty || accountingUserId.isEmpty) {
      setState(() => _accountingError = _ar
          ? 'اكتب رقم الحساب ومستخدم المحاسبة الاتنين.'
          : 'Enter both the account id and the accounting user id.');
      return;
    }
    setState(() {
      _accountingBusy = true;
      _accountingError = null;
      _accountingInfo = null;
    });
    try {
      final code = await widget.bridge
          .savePrinterAccounting(
            printerId: widget.printer.id,
            accountId: accountId,
            accountingUserId: accountingUserId,
          )
          .timeout(const Duration(seconds: 20));
      if (!mounted) return;
      setState(() {
        _accountingBusy = false;
        if (code == null) {
          _accountingSaved = true;
          _accountingInfo = _ar ? 'تم حفظ بيانات الحساب.' : 'Accounting details saved.';
        } else {
          _accountingError = _accountingMessage(code);
        }
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _accountingBusy = false;
        _accountingError = e.toString();
      });
    }
  }

  bool get _ar => Localizations.localeOf(context).languageCode == 'ar';

  /// Removing the saved login cannot be undone: the password is never shown again, so one mis-tap
  /// next to Save could cost the user a password they cannot retype. Ask before destroying it.
  Future<void> _confirmClear() async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: Text(l10n.credClearConfirmTitle),
        content: Text(l10n.credClearConfirmBody),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: Text(l10n.credClearCancel),
          ),
          FilledButton(
            key: const ValueKey('credentials-clear-confirm'),
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: Text(l10n.credClearConfirm),
          ),
        ],
      ),
    );
    if (confirmed == true && mounted) await _save(clear: true);
  }

  Future<void> _save({bool clear = false}) async {
    if (_busy) return;
    final hadSaved = widget.printer.hasSavedCredentials;
    if (!clear && _password.text.isEmpty && !hadSaved) {
      setState(() => _error = _ar ? 'اكتب كلمة المرور أولًا.' : 'Enter the password first.');
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
      _info = null;
    });
    try {
      final result = await widget.bridge
          .savePrinterCredentials(
            printerId: widget.printer.id,
            user: _user.text.trim(),
            password: _password.text,
            clear: clear,
          )
          .timeout(const Duration(seconds: 20));
      if (!mounted) return;
      if (!result.available || !result.ok) {
        setState(() {
          _busy = false;
          _error = result.message.isNotEmpty
              ? result.message
              : (result.error.isNotEmpty
                  ? result.error
                  : (_ar ? 'تعذر حفظ البيانات.' : 'Could not save the login.'));
        });
        return;
      }
      _password.clear();
      if (clear) _user.clear();
      setState(() {
        _busy = false;
        _info = clear
            ? (_ar ? 'تم مسح بيانات الدخول.' : 'Login removed.')
            : (_ar ? 'تم الحفظ. هتتستخدم في الطباعة القادمة.' : 'Saved. It will be used for the next print.');
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _error = e.toString();
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final printer = widget.printer;
    final saved = printer.hasSavedCredentials;
    return SectionCard(
      title: _ar ? 'بيانات دخول الطابعة' : 'Printer login',
      subtitle: _ar
          ? 'للطابعات اللي بتطلب اسم مستخدم وكلمة مرور قبل الطباعة'
          : 'For printers that ask for a username and password before printing',
      accentHairline: true,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          InlineBanner(
            variant: saved ? InlineBannerVariant.info : InlineBannerVariant.warning,
            dense: true,
            message: saved
                ? (_ar ? 'في بيانات محفوظة (مشفرة) لهذه الطابعة.' : 'A login is saved (encrypted) for this printer.')
                : (_ar
                    ? 'مفيش بيانات محفوظة. احفظها لو الطابعة بترفض الطباعة.'
                    : 'No login saved. Add one if the printer rejects print jobs.'),
          ),
          if (credentialsSentInCleartext(printer.primaryProtocol)) ...[
            const SizedBox(height: 12),
            InlineBanner(
              key: const ValueKey('credentials-plain-ipp-warning'),
              variant: InlineBannerVariant.warning,
              message: credentialsText(_ar ? 'ar' : 'en', 'plainIppWarn'),
            ),
          ],
          if (!credentialsSentInCleartext(printer.primaryProtocol)) ...[
            const SizedBox(height: 12),
            Text(credentialsText(_ar ? 'ar' : 'en', 'plainIppWarn'),
                key: const ValueKey('credentials-transport-policy')),
          ],
          const SizedBox(height: 12),
          TextField(
            key: const ValueKey('credentials-user'),
            controller: _user,
            enabled: !_busy,
            autocorrect: false,
            textInputAction: TextInputAction.next,
            decoration: InputDecoration(
              label: fieldLabel(_ar ? 'اسم المستخدم' : 'Username'),
              prefixIcon: const Icon(Icons.person_rounded),
            ),
          ),
          const SizedBox(height: 12),
          TextField(
            key: const ValueKey('credentials-password'),
            controller: _password,
            enabled: !_busy,
            obscureText: _obscure,
            autocorrect: false,
            enableSuggestions: false,
            // Same set as the secure-print PIN field: the keyboard learning store and autofill are
            // exactly the leak this protects against, and obscureText alone does not stop either.
            enableIMEPersonalizedLearning: false,
            autofillHints: const <String>[],
            decoration: InputDecoration(
              label: fieldLabel(saved
                  ? (_ar ? 'كلمة مرور جديدة (اتركها فاضية للإبقاء على المحفوظة)' : 'New password (leave empty to keep the saved one)')
                  : (_ar ? 'كلمة المرور' : 'Password')),
              prefixIcon: const Icon(Icons.lock_rounded),
              suffixIcon: IconButton(
                tooltip: _ar ? 'إظهار/إخفاء' : 'Show/hide',
                icon: Icon(_obscure ? Icons.visibility_rounded : Icons.visibility_off_rounded),
                onPressed: () => setState(() => _obscure = !_obscure),
              ),
            ),
          ),
          if (_error != null) ...[
            const SizedBox(height: 12),
            InlineBanner(variant: InlineBannerVariant.critical, dense: true, message: _error!),
          ],
          if (_info != null) ...[
            const SizedBox(height: 12),
            InlineBanner(variant: InlineBannerVariant.info, dense: true, message: _info!),
          ],
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                flex: 2,
                child: FilledButton.icon(
                  key: const ValueKey('credentials-save'),
                  onPressed: _busy ? null : () => _save(),
                  icon: _busy
                      ? const SizedBox(
                          width: 18,
                          height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white))
                      : const Icon(Icons.save_rounded),
                  label: Text(_ar ? 'حفظ' : 'Save'),
                ),
              ),
            ],
          ),
          // Removing a saved login destroys something the user may not be able to retype, so
          // it is separated from Save and it asks first.
          if (saved) ...[
            const SizedBox(height: 4),
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: OutlinedButton.icon(
                key: const ValueKey('credentials-clear'),
                onPressed: _busy ? null : _confirmClear,
                icon: const Icon(Icons.delete_outline_rounded),
                label: Text(AppLocalizations.of(context).credClearConfirm),
                style: OutlinedButton.styleFrom(
                  foregroundColor: Theme.of(context).colorScheme.error,
                ),
              ),
            ),
          ],
          const SizedBox(height: 20),
          const Divider(height: 1),
          const SizedBox(height: 16),
          // Row 43.1 (accounting half): the two strings a job-accounting printer asks for, kept per
          // printer so they are not retyped for every job. The PIN is deliberately not here.
          Text(
            _ar ? 'بيانات حساب الطباعة' : 'Job accounting',
            style: Theme.of(context).textTheme.titleSmall,
          ),
          const SizedBox(height: 4),
          Text(
            _ar
                ? 'الحساب اللي الطابعة بتسأل عنه مع كل شغل. بيتحفظ على الجهاز ومش سر.'
                : 'The account the printer asks for with each job. Saved on this device; it is not a secret.',
            style: Theme.of(context).textTheme.bodySmall,
          ),
          const SizedBox(height: 12),
          TextField(
            key: const ValueKey('accounting-account-id'),
            controller: _accountId,
            enabled: !_accountingBusy,
            autocorrect: false,
            textInputAction: TextInputAction.next,
            decoration: InputDecoration(
              label: fieldLabel(_ar ? 'رقم الحساب' : 'Account id'),
              prefixIcon: const Icon(Icons.numbers_rounded),
            ),
          ),
          const SizedBox(height: 12),
          TextField(
            key: const ValueKey('accounting-user-id'),
            controller: _accountingUser,
            enabled: !_accountingBusy,
            autocorrect: false,
            textInputAction: TextInputAction.done,
            decoration: InputDecoration(
              label: fieldLabel(_ar ? 'مستخدم المحاسبة' : 'Accounting user id'),
              prefixIcon: const Icon(Icons.badge_rounded),
            ),
          ),
          if (_accountingError != null) ...[
            const SizedBox(height: 12),
            InlineBanner(
              key: const ValueKey('accounting-error'),
              variant: InlineBannerVariant.critical,
              dense: true,
              message: _accountingError!,
            ),
          ],
          if (_accountingInfo != null) ...[
            const SizedBox(height: 12),
            InlineBanner(
              key: const ValueKey('accounting-saved'),
              variant: InlineBannerVariant.info,
              dense: true,
              message: _accountingInfo!,
            ),
          ],
          const SizedBox(height: 12),
          Align(
            alignment: AlignmentDirectional.centerStart,
            child: FilledButton.tonalIcon(
              key: const ValueKey('accounting-save'),
              onPressed: _accountingBusy ? null : _saveAccounting,
              icon: const Icon(Icons.save_rounded),
              label: Text(_accountingSaved
                  ? (_ar ? 'تحديث بيانات الحساب' : 'Update accounting')
                  : (_ar ? 'حفظ بيانات الحساب' : 'Save accounting')),
            ),
          ),
        ],
      ),
    );
  }
}
