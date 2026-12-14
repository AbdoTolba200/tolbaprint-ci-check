import 'dart:async';
import 'dart:io' show File;

import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../bridge/tolba_bridge.dart';
import '../models/print_service_nfc.dart';
import '../models/still_photo.dart';
import '../models/app_models.dart';
import '../navigation/app_destinations.dart';
import '../theme/app_theme.dart';
import '../widgets/bidi_text.dart';
import '../widgets/banner.dart';
import '../widgets/info_tile.dart';
import '../widgets/printer_card.dart';
import '../widgets/section_card.dart';
import '../widgets/section_header.dart';
import 's1_strings.dart';
import '../widgets/field_label.dart';

/// Manual add — the complete flow, no longer a dead end:
/// form (name, host, port, protocol, notes) with validation → real
/// `probeHostAddress` probe with loading state → honest probe-result card
/// (reachable / classification / protocol / confidence, unknown stays
/// unknown) → `saveManualPrinter` → on success select the returned printer
/// and jump to its details; on failure a real-error banner. When the probe
/// cannot reach the device the user may still save ("add anyway") — the core
/// enriches the printer's identity later.
class ManualAddPrinterScreen extends StatefulWidget {
  const ManualAddPrinterScreen({
    super.key,
    required this.bridge,
    this.setSection,
    this.capturePhoto,
  });

  final TolbaBridge bridge;

  /// Row 50.27: the place photo's capture. Injected so a test can answer without a camera; the
  /// default is the one capture path every camera feature uses, so the app has no second one.
  final Future<StillPhotoResult> Function()? capturePhoto;

  /// Present when the shell passes the section setter (optional so the
  /// current app.dart call site keeps compiling); enables the jump to the
  /// saved printer's details after a successful save.
  final void Function(AppSection)? setSection;

  @override
  State<ManualAddPrinterScreen> createState() => _ManualAddPrinterScreenState();
}

class _ManualAddPrinterScreenState extends State<ManualAddPrinterScreen> {
  final GlobalKey<FormState> _formKey = GlobalKey<FormState>();
  /// Anchors the probe's verdict card so it can be scrolled into view when it appears.
  final GlobalKey _probeCardKey = GlobalKey();
  final TextEditingController _nameController = TextEditingController();
  final TextEditingController _hostController = TextEditingController();
  final TextEditingController _protocolController = TextEditingController();
  final TextEditingController _portController = TextEditingController();
  final TextEditingController _notesController = TextEditingController();
  final TextEditingController _roomController = TextEditingController();

  /// Row 50.27: the place photo the camera wrote, and the reason it is not there when it is not.
  /// Empty means no photo, which is a printer saved without one rather than a photo invented.
  String _placePhotoPath = '';
  bool _capturingPhoto = false;
  String? _photoError;

  bool _probing = false;
  bool _saving = false;
  HostProbeResult? _probeResult;
  String? _saveError; // real backend error text for the honest banner

  /// Channel calls that gate a button (probe / save) must never outlive this
  /// budget — a wedged native call otherwise keeps BOTH buttons disabled
  /// forever (they disable each other while a call is in flight).
  static const Duration _opTimeout = Duration(seconds: 20);

  static final RegExp _ipv4OrHostname = RegExp(
    r'^(((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)|'
    r'[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*)$',
  );

  @override
  void initState() {
    super.initState();
    // Row 3.1: a tapped NFC tag prefills the address. The user still presses probe and save.
    widget.bridge.nfcTag.addListener(_onNfcTag);
    widget.bridge.startNfcTagListening();
  }

  void _onNfcTag() {
    final tag = widget.bridge.nfcTag.value;
    final hp = tag == null ? null : nfcHostPort(tag.discoveryTarget);
    if (hp == null || !mounted) return;
    setState(() {
      _hostController.text = hp.host;
      if (hp.port != null) _portController.text = '${hp.port}';
      _probeResult = null;
    });
  }

  @override
  void dispose() {
    widget.bridge.nfcTag.removeListener(_onNfcTag);
    widget.bridge.stopNfcTagListening();
    _nameController.dispose();
    _hostController.dispose();
    _protocolController.dispose();
    _portController.dispose();
    _notesController.dispose();
    _roomController.dispose();
    super.dispose();
  }

  /// True only while the form is validated on behalf of a probe.
  ///
  /// A printer's name is what a person needs to keep a printer, not to find out whether an address
  /// answers. printer-sim run 48 tapped Test connection on a form with the host, port and protocol
  /// filled and an empty name, and got "Please enter a printer name" instead of a verdict, so the
  /// probe never ran. Saving still requires the name; testing does not.
  bool _validatingForProbe = false;

  String? _validateName(String? value) {
    if (_validatingForProbe) return null;
    if ((value?.trim() ?? '').isEmpty) {
      return PrintersClusterStrings.of(context, 'nameRequired');
    }
    return null;
  }

  String? _validateHost(String? value) {
    final l10n = AppLocalizations.of(context);
    final host = value?.trim() ?? '';
    if (host.isEmpty) return l10n.hostRequired;
    if (!_ipv4OrHostname.hasMatch(host)) return l10n.hostInvalid;
    return null;
  }

  String? _validateProtocol(String? value) {
    final l10n = AppLocalizations.of(context);
    final protocol = (value?.trim() ?? '').toUpperCase();
    // IPPS is accepted: the host stores it as IPP over TLS (ManualProtocolChoice),
    // so the entry reaches the transport as a TLS endpoint instead of becoming AUTO.
    if (protocol.isEmpty ||
        const ['AUTO', 'IPP', 'IPPS', 'HTTPS', 'RAW', 'LPD'].contains(protocol)) {
      return null;
    }
    return l10n.protocolInvalid;
  }

  String? _validatePort(String? value) {
    final l10n = AppLocalizations.of(context);
    final port = (value?.trim() ?? '');
    if (port.isEmpty) return null;
    final parsed = int.tryParse(port);
    if (parsed == null || parsed < 1 || parsed > 65535) return l10n.portInvalid;
    return null;
  }

  bool get _formValid => _formKey.currentState?.validate() ?? false;

  Future<void> _testConnection() async {
    final l10n = AppLocalizations.of(context);
    // Re-entrancy guard: the buttons disable themselves only on the next
    // rebuild, so taps inside that window must not stack two calls.
    if (_probing || _saving) return;
    // The name is not the probe's business: validate everything else, and let Save ask for it.
    _validatingForProbe = true;
    final bool formValidForProbe = _formValid;
    _validatingForProbe = false;
    if (!formValidForProbe) return;
    final host = _hostController.text.trim();
    final port = int.tryParse(_portController.text.trim());
    setState(() {
      _probing = true;
      _probeResult = null;
      _saveError = null;
    });
    HostProbeResult result;
    try {
      result = await widget.bridge
          .probeHostAddress(host, port)
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('probeHostAddress timed out'));
    } catch (_) {
      // try/catch guarantees `_probing` resets on EVERY path — a hung probe
      // must not leave the form (probe AND save) disabled forever.
      if (!mounted) return;
      result = HostProbeResult(
        available: true,
        // The probe timed out: nothing answered inside the budget, which is unknown, not a no.
        reachable: null,
        message: s1(l10n.localeName, 'opTimeout'),
      );
    }
    if (!mounted) return;
    setState(() {
      _probing = false;
      _probeResult = result;
    });
    // The verdict card is drawn below the form and its buttons, so on a phone it lands off-screen and
    // the tap reads as "nothing happened". printer-sim run 52 pressed Test connection, the probe
    // answered, and the dump held no verdict at all because the card was below the fold. Bring it
    // into view so the answer to the question the user asked is where they are looking.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final ctx = _probeCardKey.currentContext;
      if (ctx != null && mounted) {
        // Row 50.74: zero under reduce motion - the field is brought into view without the glide.
        Scrollable.ensureVisible(ctx,
            duration: TolbaMotion.of(ctx, const Duration(milliseconds: 250)), alignment: 0.1);
      }
    });
    if (!result.available) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: BidiText(_probeMessage(l10n, result, l10n.probeUnavailable))),
      );
    }
  }

  /// Row 50.27: one capture, and only a saved file is kept. A cancelled capture changes nothing; a
  /// refusal or a failure says so and keeps no path, because a printer saved with a photo path to a
  /// file the camera never wrote is a promise the details screen would have to break later.
  Future<void> _capturePlacePhoto() async {
    if (_capturingPhoto || _probing || _saving) return;
    setState(() {
      _capturingPhoto = true;
      _photoError = null;
    });
    StillPhotoResult result;
    try {
      final capture = widget.capturePhoto ?? widget.bridge.captureStillPhoto;
      result = await capture();
    } catch (error) {
      result = StillPhotoResult.failed('camera_failed', '$error');
    }
    if (!mounted) return;
    final bool denied = result.code == 'camera_permission_denied' ||
        result.code == 'camera_permission_denied_permanently';
    final String? failure = result.status == StillPhotoStatus.failed
        ? PrintersClusterStrings.of(context, denied ? 'placePhotoDenied' : 'placePhotoFailed')
        : null;
    setState(() {
      _capturingPhoto = false;
      if (result.isSaved) {
        _placePhotoPath = result.path;
      } else if (failure != null) {
        _photoError = failure;
      }
    });
  }

  /// The photo the camera wrote, drawn as a thumbnail so the person can see what they attached, and
  /// named under it. A file that is gone, or one the decoder cannot read, draws the frame's icon and
  /// the reason instead of an empty frame: the camera writes into the cache, and the system can evict
  /// that file between the capture and the save. What the profile keeps is the host's own copy.
  Widget _placePhotoPreview(BuildContext context) {
    final file = File(_placePhotoPath);
    final exists = file.existsSync();
    final name = _placePhotoPath.split('/').last;
    return Container(
      key: const Key('manual-add-place-photo-preview'),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: Theme.of(context).colorScheme.outlineVariant),
      ),
      child: Row(
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(8),
            child: exists
                ? Image.file(
                    file,
                    key: const Key('manual-add-place-photo-thumb'),
                    width: 72,
                    height: 72,
                    fit: BoxFit.cover,
                    errorBuilder: (context, error, stack) => _placePhotoFrame(context),
                  )
                : _placePhotoFrame(context),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: BidiText(
              exists ? name : PrintersClusterStrings.of(context, 'placePhotoMissing'),
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }

  /// The frame drawn when there is no picture to draw: the same size as the thumbnail, so the row does
  /// not jump, and an icon that says which of the two cases this is.
  Widget _placePhotoFrame(BuildContext context) {
    final exists = File(_placePhotoPath).existsSync();
    return Container(
      width: 72,
      height: 72,
      color: Theme.of(context).colorScheme.surfaceContainerHighest,
      child: Icon(
        exists ? Icons.broken_image_rounded : Icons.image_not_supported_rounded,
        size: TolbaSizes.iconMd,
        color: Theme.of(context).colorScheme.outline,
      ),
    );
  }

  Future<void> _savePrinter() async {
    final l10n = AppLocalizations.of(context);
    if (!_formValid || _saving || _probing) return;
    // Row 50.27: a photo whose file is gone is not sent. A path the host cannot read would store a
    // photo that is not there, so the path is dropped and the screen says why.
    var photoPath = _placePhotoPath;
    if (photoPath.isNotEmpty && !File(photoPath).existsSync()) {
      photoPath = '';
      _photoError = PrintersClusterStrings.of(context, 'placePhotoMissing');
    }
    setState(() {
      _saveError = null;
      _saving = true;
    });

    PrinterMutationResult result;
    try {
      result = await widget.bridge
          .saveManualPrinter(
            name: _nameController.text.trim(),
            host: _hostController.text.trim(),
            port: int.tryParse(_portController.text.trim()),
            protocol: _protocolController.text.trim().toUpperCase(),
            notes: _notesController.text.trim(),
            roomOrRole: _roomController.text.trim(),
            placePhotoPath: photoPath,
          )
          .timeout(_opTimeout, onTimeout: () => throw TimeoutException('saveManualPrinter timed out'));
    } on TimeoutException {
      // A wedged call still resets `_saving` — a hung save must not leave the
      // save button disabled forever.
      if (!mounted) return;
      result = PrinterMutationResult(
        available: true,
        ok: false,
        message: s1(l10n.localeName, 'opTimeout'),
      );
    } catch (error) {
      // Every other failure keeps its own words. Reporting a bridge error as a
      // timeout told the user the wrong thing about a save that may in fact
      // have reached the host.
      if (!mounted) return;
      result = PrinterMutationResult(
        available: true,
        ok: false,
        message: error.toString(),
      );
    }
    if (!mounted) return;
    setState(() => _saving = false);

    if (!result.ok) {
      // A translated sentence with no host text in it: the backend's error string is a developer detail, and a
      // user reading this screen cannot act on it. An old host without the save method keeps its own sentence.
      setState(() => _saveError = result.available ? l10n.manualAddSaveFailed : l10n.bridgeFeatureUnavailable);
      return;
    }

    final saved = result.printer;
    if (saved != null && saved.id.isNotEmpty) {
      widget.bridge.selectPrinter(saved.id);
    }
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(l10n.manualAddSaved)),
    );
    final setSection = widget.setSection;
    if (saved != null && setSection != null) {
      setSection(AppSection.printerDetails);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final probe = _probeResult;
    // "Add anyway": the probe ran, the host answered the method, but the
    // device did not respond — saving stays available by design.
    // 51.78: an unknown reachability is not a confirmed one, so it still counts as not confirmed
    // here - the "Add anyway" path exists for exactly that case.
    final bool probeFailedButOptional =
        probe != null && probe.available && probe.reachable != true;

    return SafeArea(
      child: ListView(
        padding: const EdgeInsets.all(20),
        children: [
          SectionHeader(
            title: l10n.manualAddTitle,
            subtitle: l10n.manualAddSubtitle,
          ),
          const SizedBox(height: 14),
          Form(
            key: _formKey,
            child: Column(
              children: [
                // 19.12 / accessibility: the field's own label is drawn by the
                // decorator and is not exposed as the editable node's name, so
                // the name is set here too.
                Semantics(
                  // container: true, because the wrapper's label does not reach the editable node
                  // without it. printer-sim run 44 dumped this screen and found all five fields as
                  // EditText nodes with empty text and empty content-desc - so a screen reader
                  // announces "edit box" and nothing else, and no label-based selector can find the
                  // field. The comment above each of these says the name was set here for
                  // accessibility; this is what makes it actually appear.
                  container: true,
                  // explicitChildNodes, because without it the wrapper merges the field into itself and
                  // the label is lost: printer-sim run 45 dumped this screen and found no node carrying
                  // any field name at all. With it, the label stays its own node and the editable node
                  // keeps its own identity, so the name is still there after the user has typed.
                  explicitChildNodes: true,
                  label: l10n.friendlyNameLabel,
                  child: TextFormField(
                    controller: _nameController,
                    validator: _validateName,
                    autovalidateMode: AutovalidateMode.onUserInteraction,
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(label: fieldLabel(l10n.friendlyNameLabel)),
                  ),
                ),
                const SizedBox(height: 12),
                Semantics(
                  // container: true, because the wrapper's label does not reach the editable node
                  // without it. printer-sim run 44 dumped this screen and found all five fields as
                  // EditText nodes with empty text and empty content-desc - so a screen reader
                  // announces "edit box" and nothing else, and no label-based selector can find the
                  // field. The comment above each of these says the name was set here for
                  // accessibility; this is what makes it actually appear.
                  container: true,
                  // explicitChildNodes, because without it the wrapper merges the field into itself and
                  // the label is lost: printer-sim run 45 dumped this screen and found no node carrying
                  // any field name at all. With it, the label stays its own node and the editable node
                  // keeps its own identity, so the name is still there after the user has typed.
                  explicitChildNodes: true,
                  label: l10n.hostLabel,
                  child: TextFormField(
                    controller: _hostController,
                    validator: _validateHost,
                    autovalidateMode: AutovalidateMode.onUserInteraction,
                    keyboardType: TextInputType.url,
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(label: fieldLabel(l10n.hostLabel)),
                  ),
                ),
                const SizedBox(height: 12),
                Semantics(
                  // container: true, because the wrapper's label does not reach the editable node
                  // without it. printer-sim run 44 dumped this screen and found all five fields as
                  // EditText nodes with empty text and empty content-desc - so a screen reader
                  // announces "edit box" and nothing else, and no label-based selector can find the
                  // field. The comment above each of these says the name was set here for
                  // accessibility; this is what makes it actually appear.
                  container: true,
                  // explicitChildNodes, because without it the wrapper merges the field into itself and
                  // the label is lost: printer-sim run 45 dumped this screen and found no node carrying
                  // any field name at all. With it, the label stays its own node and the editable node
                  // keeps its own identity, so the name is still there after the user has typed.
                  explicitChildNodes: true,
                  label: l10n.protocolLabel,
                  child: TextFormField(
                    controller: _protocolController,
                    validator: _validateProtocol,
                    autovalidateMode: AutovalidateMode.onUserInteraction,
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(
                      label: fieldLabel(l10n.protocolLabel),
                      helperText: l10n.protocolHelper,
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                Semantics(
                  // container: true, because the wrapper's label does not reach the editable node
                  // without it. printer-sim run 44 dumped this screen and found all five fields as
                  // EditText nodes with empty text and empty content-desc - so a screen reader
                  // announces "edit box" and nothing else, and no label-based selector can find the
                  // field. The comment above each of these says the name was set here for
                  // accessibility; this is what makes it actually appear.
                  container: true,
                  // explicitChildNodes, because without it the wrapper merges the field into itself and
                  // the label is lost: printer-sim run 45 dumped this screen and found no node carrying
                  // any field name at all. With it, the label stays its own node and the editable node
                  // keeps its own identity, so the name is still there after the user has typed.
                  explicitChildNodes: true,
                  label: l10n.portLabel,
                  child: TextFormField(
                    controller: _portController,
                    validator: _validatePort,
                    autovalidateMode: AutovalidateMode.onUserInteraction,
                    keyboardType: const TextInputType.numberWithOptions(decimal: false),
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(
                      label: fieldLabel(l10n.portLabel),
                      helperText: l10n.portHelper,
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                Semantics(
                  // container: true, because the wrapper's label does not reach the editable node
                  // without it. printer-sim run 44 dumped this screen and found all five fields as
                  // EditText nodes with empty text and empty content-desc - so a screen reader
                  // announces "edit box" and nothing else, and no label-based selector can find the
                  // field. The comment above each of these says the name was set here for
                  // accessibility; this is what makes it actually appear.
                  container: true,
                  // explicitChildNodes, because without it the wrapper merges the field into itself and
                  // the label is lost: printer-sim run 45 dumped this screen and found no node carrying
                  // any field name at all. With it, the label stays its own node and the editable node
                  // keeps its own identity, so the name is still there after the user has typed.
                  explicitChildNodes: true,
                  label: PrintersClusterStrings.of(context, 'notesLabel'),
                  child: TextFormField(
                    controller: _notesController,
                    maxLines: 2,
                    textInputAction: TextInputAction.newline,
                    decoration: InputDecoration(
                      label: fieldLabel(PrintersClusterStrings.of(context, 'notesLabel')),
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                // Row 50.27: where the printer stands, in the person's own words. It is stored in the
                // printer's own profile, not folded into the note.
                Semantics(
                  // Same shape as the fields above: container + explicitChildNodes is what makes the
                  // name reach the editable node, so a screen reader announces the field's own name.
                  container: true,
                  explicitChildNodes: true,
                  label: PrintersClusterStrings.of(context, 'roomOrRoleLabel'),
                  child: TextFormField(
                    controller: _roomController,
                    textInputAction: TextInputAction.next,
                    decoration: InputDecoration(
                      label: fieldLabel(PrintersClusterStrings.of(context, 'roomOrRoleLabel')),
                      helperText: PrintersClusterStrings.of(context, 'roomOrRoleHelper'),
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                // Row 50.27: the photo of the place. Only a file that is really there is kept, and a
                // refusal is said out loud rather than shown as an empty frame.
                Semantics(
                  container: true,
                  explicitChildNodes: true,
                  label: PrintersClusterStrings.of(context, 'placePhotoTitle'),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: OutlinedButton.icon(
                              key: const Key('manual-add-place-photo'),
                              onPressed: (_capturingPhoto || _probing || _saving)
                                  ? null
                                  : _capturePlacePhoto,
                              icon: _capturingPhoto
                                  ? const SizedBox(
                                      width: 18,
                                      height: 18,
                                      child: CircularProgressIndicator(strokeWidth: 2),
                                    )
                                  : const Icon(Icons.add_a_photo_rounded),
                              label: Text(
                                _placePhotoPath.isEmpty
                                    ? PrintersClusterStrings.of(context, 'placePhotoAdd')
                                    : PrintersClusterStrings.of(context, 'placePhotoRetake'),
                              ),
                            ),
                          ),
                          if (_placePhotoPath.isNotEmpty) ...[
                            const SizedBox(width: 8),
                            TextButton(
                              key: const Key('manual-add-place-photo-remove'),
                              onPressed: (_probing || _saving)
                                  ? null
                                  : () => setState(() {
                                        _placePhotoPath = '';
                                        _photoError = null;
                                      }),
                              child: Text(
                                PrintersClusterStrings.of(context, 'placePhotoRemove'),
                              ),
                            ),
                          ],
                        ],
                      ),
                      const SizedBox(height: 4),
                      Text(
                        PrintersClusterStrings.of(context, 'placePhotoHelper'),
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                      if (_placePhotoPath.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        _placePhotoPreview(context),
                      ],
                      if (_photoError != null) ...[
                        const SizedBox(height: 8),
                        InlineBanner(
                          variant: InlineBannerVariant.critical,
                          message: _photoError!,
                        ),
                      ],
                    ],
                  ),
                ),
                const SizedBox(height: 18),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton.icon(
                        onPressed: _probing || _saving ? null : _testConnection,
                        icon: _probing
                            ? const SizedBox(
                                width: 18,
                                height: 18,
                                child: CircularProgressIndicator(strokeWidth: 2),
                              )
                            : const Icon(Icons.link_rounded),
                        label: Text(_probing ? l10n.testing : l10n.testConnection),
                      ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: FilledButton.icon(
                        onPressed: _probing || _saving ? null : _savePrinter,
                        icon: _saving
                            ? const SizedBox(
                                width: 18,
                                height: 18,
                                child: CircularProgressIndicator(strokeWidth: 2),
                              )
                            : const Icon(Icons.save_rounded),
                        label: Text(_saving ? l10n.manualAddSaving : l10n.manualAddSave),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),

          // Honest "add anyway" guidance: the probe could not reach the
          // device, but saving is still offered (the core enriches later).
          // The probe card below already carries the verbatim probe message.
          if (probeFailedButOptional) ...[
            const SizedBox(height: 16),
            InlineBanner(
              variant: InlineBannerVariant.warning,
              icon: Icons.add_link_rounded,
              message: PrintersClusterStrings.of(context, 'addAnywayHint'),
            ),
          ],

          if (_saveError != null) ...[
            const SizedBox(height: 16),
            InlineBanner(
              variant: InlineBannerVariant.critical,
              message: _saveError!,
            ),
          ],

          if (probe != null) ...[
            const SizedBox(height: 16),
            ProbeResultCard(key: _probeCardKey, result: probe),
          ],
          const SizedBox(height: 40),
        ],
      ),
    );
  }
}

/// 51.49: what one port's state means, in the language on screen. Three fragments, not five: a
/// refused port, a port that said nothing (timedOut and unreachable are both "no answer" to a
/// person), and a port the phone could not send to. The phone-side one is separate on purpose -
/// telling someone their printer refused when their phone could not send is the defect this row
/// exists to remove.
String _portFailureSentence(AppLocalizations l10n, String state) {
  switch (state) {
    case 'refused':
      return l10n.probePortRefused;
    case 'couldNotSend':
      return l10n.probePortCouldNotSend;
    default:
      return l10n.probePortSilent;
  }
}

String _probeMessage(AppLocalizations l10n, HostProbeResult result, String fallback) {
  if (result.reasonKey.isNotEmpty) return s1(l10n.localeName, result.reasonKey);
  return result.message.isEmpty ? fallback : result.message;
}

/// Probe result card — the verdict, and the reasoning behind it (row 51.43): which ports were probed,
/// which answered and how long each took, what the host read, and a line when part of the probe could
/// not run. Unknown/absent values stay absent; nothing is invented.
///
/// Public so a test can pump it with a result the host could actually have sent.
class ProbeResultCard extends StatelessWidget {
  const ProbeResultCard({super.key, required this.result});

  final HostProbeResult result;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final lang = l10n.localeName;
    // 51.78: three answers, three presentations. The warning colour is the screen asserting that
    // the host did not answer, so an unknown answer must not borrow it - that would move the lie
    // from the sentence to the colour. Unknown gets the neutral outline the unavailable card
    // already uses, its own icon, and a sentence that says the app could not ask.
    final Color color;
    final IconData icon;
    final String verdict;
    if (!result.available) {
      color = Theme.of(context).colorScheme.outline;
      icon = Icons.info_outline_rounded;
      verdict = l10n.probeUnavailable;
    } else if (result.reachable == true) {
      color = TolbaColors.success;
      icon = Icons.check_circle_rounded;
      verdict = l10n.probeReachable;
    } else if (result.reachable == false) {
      color = TolbaColors.warning;
      icon = Icons.cancel_outlined;
      verdict = l10n.probeUnreachable;
    } else {
      color = Theme.of(context).colorScheme.outline;
      icon = Icons.help_outline_rounded;
      // The host names which unknown it was when it can (nothing answered, or the phone could not
      // send); the new sentence is the fallback for an unknown with no reason.
      verdict = result.reachableReason.isNotEmpty
          ? result.reachableReason
          : l10n.probeCouldNotAsk;
    }

    return SectionCard(
      title: l10n.manualAddProbeResult,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(icon, color: color, size: TolbaSizes.iconMd),
              const SizedBox(width: 8),
              Expanded(
                child: BidiText(
                  // Row 50.85: a key from the bridge is worded here, in the language on screen. Only
                  // a sentence the host itself sent is printed as it arrived.
                  _probeMessage(l10n, result, verdict),
                  style: TextStyle(color: color, fontWeight: FontWeight.w800, fontSize: 13),
                ),
              ),
            ],
          ),
          // 51.49: the ports that produced no answer, one line each, in the language on screen.
          // The state is the engine's word; the sentence is this screen's. Drawn only when there is
          // something to say, which is why it costs nothing on the usual case.
          if (result.available && result.portFailures.isNotEmpty) ...[
            const SizedBox(height: 6),
            for (final failure in result.portFailures)
              Padding(
                padding: const EdgeInsets.only(bottom: 2),
                child: BidiText(
                  '${failure.port}: ${_portFailureSentence(l10n, failure.state)}',
                  style: TextStyle(color: color, fontSize: 12),
                ),
              ),
          ],
          // Classification details are shown only when the native side
          // actually returned them — unknown stays unknown.
          if (result.available && result.reachable == true) ...[
            const SizedBox(height: 8),
            InfoTile(
              label: l10n.probeClassification,
              value: result.classification.isEmpty ? l10n.probeUnknown : result.classification,
            ),
            InfoTile(
              label: l10n.probeProtocol,
              value: result.protocol.isEmpty ? l10n.probeUnknown : result.protocol,
              mono: true,
            ),
            InfoTile(
              label: l10n.probeConfidence,
              value: result.confidence.isEmpty ? l10n.probeUnknown : result.confidence,
            ),
          ],
          // Row 51.43: the reasoning, shown whether or not the verdict was "reachable". "Nothing
          // answered" is a fact about ports, and hiding it is how this card came to show the verdict
          // alone. Each block appears only when the host sent something for it.
          if (result.probedPorts.isNotEmpty) ...[
            const SizedBox(height: 8),
            InfoTile(
              label: s1ProbeLabel(lang, 'portsProbed'),
              value: result.probedPorts.join(' · '),
              mono: true,
            ),
          ],
          for (final p in result.openPorts)
            InfoTile(
              label: s1ProbeLabel(lang, 'port'),
              value: s1ProbePortLine(
                lang,
                port: p.port,
                open: p.open,
                responseTimeMs: p.responseTimeMs,
                serviceHint: p.serviceHint,
              ),
              mono: true,
            ),
          if (result.evidence.isNotEmpty) ...[
            const SizedBox(height: 8),
            InfoTile(
              label: s1ProbeLabel(lang, 'hostRead'),
              value: result.evidence.join(' · '),
              dense: true,
            ),
          ],
          if (result.probeErrors.isNotEmpty) ...[
            const SizedBox(height: 8),
            InfoTile(
              label: s1ProbeLabel(lang, 'incomplete'),
              value: result.probeErrors.join(' · '),
              dense: true,
            ),
          ],
        ],
      ),
    );
  }
}
