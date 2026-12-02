import 'package:flutter/material.dart';

import '../bridge/tolba_bridge.dart';
import 'link_cache.dart';
import 'shared_link_sheet.dart';
import 'shared_link_strings.dart';

/// Takes a link the user shared to the app (share sheet, or "open with" from a
/// browser) and offers to print it.
///
/// The link has one source only: `takePendingSharedLink`, which is one-shot. It
/// is taken once at bootstrap, and again on each `shared_link` doorbell event.
/// The event carries no URL by design, so the bootstrap and the event can never
/// open two sheets for the same link.
/// Drains pending links one at a time.
///
/// An empty answer normally means "nothing new" and ends the drain. It does NOT
/// when a doorbell arrived while the take was in flight: that link can be
/// pending at this moment, so the drain asks again instead of leaving it behind
/// until the next app start. [maxRounds] is a hard stop against a host that keeps
/// answering empty while asking for a retry.
Future<void> drainPendingLinks({
  required Future<String> Function() take,
  required Future<void> Function(String url) offer,
  required bool Function() retryRequested,
  int maxRounds = 10,
}) async {
  var emptyRounds = 0;
  while (emptyRounds < maxRounds) {
    final url = await take();
    if (url.trim().isEmpty) {
      if (!retryRequested()) return;
      emptyRounds++;
      continue;
    }
    // A link was offered: the stop counter starts again, so a long session with
    // occasional links is never cut short.
    emptyRounds = 0;
    await offer(url);
  }
}

/// The take step the intake uses. While a submit is in flight the link is NOT
/// taken: the take is one-shot, so consuming it there would lose it. The pending
/// marker is set so the submit's settle listener comes back for it, and an empty
/// answer is returned without touching the native side.
Future<String> takeUnlessSubmitting({
  required bool Function() inFlight,
  required bool Function() active,
  required Future<String> Function() take,
  required void Function(bool pending) setPending,
}) {
  if (!active() || inFlight()) {
    // A link that could not be taken is still pending.
    setPending(true);
    return Future<String>.value('');
  }
  setPending(false);
  return take();
}

/// The retry rule for the drain. An empty answer means "ask again" only when a
/// doorbell arrived, the widget is still mounted, and no submit is in flight: a
/// retry into a submit would spin the rounds out and end with the link pending.
bool retryUnlessSubmitting({
  required bool Function() pending,
  required bool Function() active,
  required bool Function() inFlight,
}) =>
    pending() && active() && !inFlight();

class SharedLinkIntake extends StatefulWidget {
  const SharedLinkIntake({
    super.key,
    required this.bridge,
    required this.onReady,
    required this.child,
  });

  final TolbaBridge bridge;

  /// Called once the fetched file was handed to the print flow.
  final VoidCallback onReady;

  final Widget child;

  @override
  State<SharedLinkIntake> createState() => _SharedLinkIntakeState();
}

class _SharedLinkIntakeState extends State<SharedLinkIntake> {
  // One in-flight flag covers take + sheet: the doorbell and the bootstrap call
  // can never both run it.
  bool _busy = false;
  // A doorbell that arrived while a sheet was open: the link is still pending on
  // the native side, so it is offered after the sheet closes instead of being
  // dropped or replacing what the user is reading.
  bool _again = false;

  @override
  void initState() {
    super.initState();
    widget.bridge.sharedLinkDoorbell.addListener(_onDoorbell);
    widget.bridge.submitInFlight.addListener(_onSubmitSettled);
    // A link that arrived while the app was closed, or before this widget
    // existed, is taken once here.
    WidgetsBinding.instance.addPostFrameCallback((_) => _take());
  }

  @override
  void dispose() {
    widget.bridge.sharedLinkDoorbell.removeListener(_onDoorbell);
    widget.bridge.submitInFlight.removeListener(_onSubmitSettled);
    super.dispose();
  }

  void _onDoorbell() {
    // A submit in flight is handled by takeUnlessSubmitting, which refuses the
    // take and leaves the link pending. Checking it here as well would mean the
    // guard is only tested where all its copies exist.
    if (_busy) {
      _again = true;
      return;
    }
    _take();
  }

  void _onSubmitSettled() {
    if (widget.bridge.submitInFlight.value) return;
    if (_again) _take();
  }

  Future<void> _take() async {
    if (_busy || !mounted) return;
    _busy = true;
    try {
      await drainPendingLinks(
        // The submit check belongs before the native take: the take is one-shot,
        // so a check inside _offer would come after the link was already
        // consumed. Both callbacks are the shared functions the tests drive.
        take: () => takeUnlessSubmitting(
          inFlight: () => widget.bridge.submitInFlight.value,
          active: () => mounted,
          take: widget.bridge.takePendingSharedLink,
          setPending: (pending) => _again = pending,
        ),
        retryRequested: () => retryUnlessSubmitting(
          pending: () => _again,
          active: () => mounted,
          inFlight: () => widget.bridge.submitInFlight.value,
        ),
        offer: _offer,
      );
    } finally {
      _busy = false;
    }
  }

  Future<void> _offer(String url) async {
    if (!mounted) return;
    // Nothing is fetched before the user taps Download and print.
    final go = await showSharedLinkSheet(
      context,
      url: url,
      // Say plainly that this replaces what is already being prepared.
      replacesDraft: widget.bridge.preview.fileName.isNotEmpty,
    );
    if (!mounted || !go) return;
    final fetched = await widget.bridge.fetchUrlForPrint(url);
    if (!mounted) return;
    // fetchUrlForPrint always returns a map: URL_INVALID for a blank or web
    // call, NO_RESPONSE when the host does not answer, and the exception text
    // when the call throws. There is no null case to guard here.
    final path = fetched['outputPath']?.toString() ?? '';
    if (fetched['ok'] != true || path.isEmpty) {
      await showSharedLinkFailure(context, fetched['reason']?.toString());
      return;
    }
    // A submit can start while this download runs, and there is no modal between
    // Download and the confirm screen. Handing the file over now would swap the
    // source and jump the user to Preview mid-submit, so the file is dropped and
    // the link is reported as not used.
    if (widget.bridge.submitInFlight.value) {
      await discardCachedFile(path);
      if (!mounted) return;
      await showSharedLinkFailure(
        context,
        null,
        message: sharedLinkText(Localizations.localeOf(context).languageCode, 'submitBusy'),
      );
      return;
    }
    final used = await widget.bridge.useScannedFile(path);
    if (!mounted) return;
    if (used == null) {
      // The file downloaded; this failure is about using it (an unsupported
      // format is refused here), so the download message would be wrong.
      await showSharedLinkFailure(context, null, usePhase: true);
      return;
    }
    widget.onReady();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
