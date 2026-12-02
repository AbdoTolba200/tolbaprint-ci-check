import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';

import '../bridge/tolba_bridge.dart';
import '../models/app_models.dart';
import 'banner.dart';
import 'credentials_strings.dart';
import 'section_card.dart';

/// Phase 2c: lets the user save the login a password-protected printer asks
/// for. The native layer encrypts it (Android Keystore) and the engine sends
/// it as HTTP Basic on every IPP request. The saved password is never shown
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

  @override
  void dispose() {
    _user.dispose();
    _password.dispose();
    super.dispose();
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
          const SizedBox(height: 12),
          TextField(
            key: const ValueKey('credentials-user'),
            controller: _user,
            enabled: !_busy,
            autocorrect: false,
            textInputAction: TextInputAction.next,
            decoration: InputDecoration(
              labelText: _ar ? 'اسم المستخدم' : 'Username',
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
              labelText: saved
                  ? (_ar ? 'كلمة مرور جديدة (اتركها فاضية للإبقاء على المحفوظة)' : 'New password (leave empty to keep the saved one)')
                  : (_ar ? 'كلمة المرور' : 'Password'),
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
        ],
      ),
    );
  }
}
