// ignore: unused_import
import 'package:intl/intl.dart' as intl;
import 'app_localizations.dart';

// ignore_for_file: type=lint

/// The translations for English (`en`).
class AppLocalizationsEn extends AppLocalizations {
  AppLocalizationsEn([String locale = 'en']) : super(locale);

  @override
  String articleEstimateAbout(int pages) {
    return 'About $pages pages';
  }

  @override
  String articleEstimateExact(int pages) {
    return '$pages pages';
  }

  @override
  String get articleEstimateLabel =>
      'The engine\'s estimate before the preview, not the final count';

  @override
  String get articleCardContinue => 'Continue to preview';

  @override
  String get articleCardTitle => 'Print an article from a link';

  @override
  String get articleCardSub =>
      'Paste the link to an article page (https). Only the article text is kept, without ads or menus, then turned into a PDF for preview. Pages behind a subscription or login are not printed.';

  @override
  String get articleCardLabel => 'Article link';

  @override
  String get articleCardButton => 'Extract article and continue';

  @override
  String get articleCardWorking => 'Fetching the article…';

  @override
  String get articleCardRendering => 'Preparing the PDF…';

  @override
  String get articleErrInvalid => 'That link is not valid.';

  @override
  String get articleErrNotHttps =>
      'Only encrypted article links (https) are accepted.';

  @override
  String get articleErrHost =>
      'That address is not allowed (this device itself or a reserved internal address).';

  @override
  String get articleErrAccess =>
      'The site refused to send the page. It may need a login or subscription. Nothing was printed.';

  @override
  String get articleErrHttp =>
      'The site answered with an error. Nothing was printed.';

  @override
  String get articleErrNotHtml =>
      'That link is not a web page. If it is a PDF or an image, use “Print from a link”.';

  @override
  String get articleErrTooLarge =>
      'The page is larger than 2 MB. Nothing was printed.';

  @override
  String get articleErrNetwork =>
      'Could not reach the site. Check the connection and try again.';

  @override
  String get articleErrRedirects =>
      'The link redirected too many times. Nothing was printed.';

  @override
  String get articleErrProtected =>
      'This page is behind a paywall or login, so it cannot be printed. Open it in your browser while signed in and print from there.';

  @override
  String get articleErrUnreadable =>
      'No readable article text was found on this page, so nothing was printed. The page may load its text with scripts or may not be an article.';

  @override
  String get articleErrRender =>
      'The article could not be turned into a PDF. Nothing was printed.';

  @override
  String get articleErrUse =>
      'The PDF was prepared but could not be opened in the print flow.';

  @override
  String catalogIdentityOnly(String name) {
    return 'Catalog match: $name. The model profile has not been downloaded yet.';
  }

  @override
  String get navHome => 'Home';

  @override
  String get navPrinters => 'Printers';

  @override
  String get navJobs => 'Jobs';

  @override
  String get navFiles => 'Files';

  @override
  String get navSettings => 'Settings';

  @override
  String get navDiscovery => 'Advanced discovery';

  @override
  String get navPrinterDetails => 'Printer details';

  @override
  String get navPrintSetup => 'Print setup';

  @override
  String get navPreview => 'Preview';

  @override
  String get navPrintConfirm => 'Print confirmation';

  @override
  String get navAlerts => 'Alerts';

  @override
  String get navDiagnostics => 'Diagnostics';

  @override
  String get navSavedPrinters => 'Saved printers';

  @override
  String get navManualAdd => 'Manual add';

  @override
  String get navWebService => 'Web service';

  @override
  String get navAiAssistant => 'Ask';

  @override
  String get navHelp => 'Help';

  @override
  String get navAbout => 'About';

  @override
  String get navSecondaryTitle => 'Advanced sections';

  @override
  String get aiTitle => 'Ask about printing';

  @override
  String get aiSubtitle =>
      'Explains printer state and failures from what the printer actually reported';

  @override
  String get aiHealthCheckFailed => 'Couldn\'t check the connection.';

  @override
  String get aiHealthChecking => 'Checking the AI provider connection…';

  @override
  String get aiHealthNotChecked => 'Not checked yet';

  @override
  String aiHealthReady(String provider) {
    return 'Connection ready via $provider';
  }

  @override
  String aiHealthUnavailable(String reason) {
    return 'Unavailable: $reason';
  }

  @override
  String get aiUnknownReason => 'unknown reason';

  @override
  String get aiHealthCheckAction => 'Check connection';

  @override
  String get aiHealthReadyHint =>
      'Ready — make sure AI is enabled and the provider key is set in Settings first.';

  @override
  String get aiNoPrinterSelected =>
      'No printer selected (general conversation)';

  @override
  String get aiLinkedPrinter => 'Printer for this question';

  @override
  String get aiChoosePrinter => 'Choose a printer…';

  @override
  String get aiExplainTitle => 'Explain printer state';

  @override
  String get aiExplaining => 'Analyzing…';

  @override
  String get aiExplainNow => 'Explain now';

  @override
  String get aiExplainHint =>
      'Select a printer first so its real data from the last check can be analyzed.';

  @override
  String get aiConfirmedFacts => 'Confirmed facts';

  @override
  String get aiInferredPossibilities => 'Inferred possibilities';

  @override
  String get aiUnknowns => 'Unknown';

  @override
  String get aiRecommendations => 'Recommendations';

  @override
  String aiCaution(String caution) {
    return 'Caution: $caution';
  }

  @override
  String get aiFactFallback => 'Fact';

  @override
  String aiFactSource(String source) {
    return '(source: $source)';
  }

  @override
  String get aiChatTitle => 'Your questions';

  @override
  String get aiChatEmpty =>
      'Ask about any printing problem or option. Your question is sent with the printer\'s model, its reported state and diagnostics, the last few print attempts and the earlier messages in this chat. Network addresses are removed before sending.';

  @override
  String get aiChatHint => 'Type your question…';

  @override
  String get discoveryTitle => 'Printer discovery';

  @override
  String get discoverySubtitle =>
      'We are looking for printing devices available on your network';

  @override
  String get refreshSearch => 'Refresh search';

  @override
  String get continueLabel => 'Continue';

  @override
  String get searchHint => 'Search by name, model, vendor or IP…';

  @override
  String get filterAll => 'All';

  @override
  String get filterConnected => 'Connected';

  @override
  String get filterOffline => 'Offline';

  @override
  String get filterFavorites => 'Favorites';

  @override
  String get filterDefault => 'Default';

  @override
  String get sortLabel => 'Sort:';

  @override
  String get sortRecent => 'Recently seen';

  @override
  String get sortName => 'Name';

  @override
  String get sortStatus => 'Status';

  @override
  String discoveredCount(int found, int total) {
    return 'Discovered devices ($found/$total)';
  }

  @override
  String get noFilterMatches =>
      'No results match the current filters — try clearing the search or changing the filter.';

  @override
  String get chooseFileFirst =>
      'Please pick a file to print first so you can continue.';

  @override
  String get emptyDiscoveryTitle => 'No printers found';

  @override
  String get emptyDiscoveryHint =>
      'Make sure the printer and the phone are on the same Wi-Fi network.';

  @override
  String get retryAction => 'Retry';

  @override
  String get jobHistoryTitle => 'Job history';

  @override
  String get jobHistorySubtitle => 'Track all previous and current print jobs';

  @override
  String get jobHistoryEmpty => 'No jobs in the history yet.';

  @override
  String get jobRetryFailed => 'Could not retry this job.';

  @override
  String get jobCancelFailed => 'Could not cancel this job.';

  @override
  String get statusQueued => 'Queued';

  @override
  String get statusSubmitted => 'Submitting';

  @override
  String get statusSpooling => 'Spooling';

  @override
  String get statusProcessing => 'Processing';

  @override
  String get statusPrinting => 'Printing';

  @override
  String get statusPending => 'Pending';

  @override
  String get statusCompleted => 'Completed';

  @override
  String get statusFailed => 'Failed';

  @override
  String get statusCancelled => 'Cancelled';

  @override
  String get jobConfirmedFromPrinter => 'Confirmed by printer';

  @override
  String get jobEstimated => 'Estimated';

  @override
  String get manualAddTitle => 'Add a printer manually';

  @override
  String get manualAddSubtitle => 'Enter an IP or hostname, protocol and port';

  @override
  String get friendlyNameLabel => 'Friendly name';

  @override
  String get hostLabel => 'IP or hostname';

  @override
  String get hostRequired => 'Please enter an IP address or hostname';

  @override
  String get hostInvalid => 'Enter a valid IP address or hostname';

  @override
  String get protocolLabel => 'Protocol';

  @override
  String get protocolHelper =>
      'Leave empty for auto-detection (AUTO / IPP / IPPS / RAW / LPD). IPPS is IPP over TLS';

  @override
  String get protocolInvalid => 'Protocol must be AUTO, IPP, RAW, LPD or empty';

  @override
  String get portLabel => 'Port';

  @override
  String get portHelper => 'Optional — e.g. 631, 9100 or 515';

  @override
  String get portInvalid => 'Enter a valid port between 1 and 65535';

  @override
  String get testConnection => 'Test connection';

  @override
  String get testing => 'Testing…';

  @override
  String get probeUnavailable =>
      'Manual connection testing is not available in the installed app version yet.';

  @override
  String get probeReachable => 'The device responds on the given address.';

  @override
  String get probeUnreachable =>
      'The device did not respond — check the address and port.';

  @override
  String get probeCouldNotAsk =>
      'The app could not run the check, so nothing was asked. Check that this phone is on the printer\'s network.';

  @override
  String get probePortRefused => 'the device refused the connection';

  @override
  String get probePortSilent => 'no answer';

  @override
  String get probePortCouldNotSend => 'the phone could not send';

  @override
  String get probeClassification => 'Classification';

  @override
  String get probeProtocol => 'Protocol';

  @override
  String get probeConfidence => 'Confidence';

  @override
  String get probeUnknown => 'Unknown';

  @override
  String get webServiceTitle => 'Local web service';

  @override
  String get webServiceSubtitle =>
      'An adaptive copy of the app interface based on screen size';

  @override
  String get webRunning => 'Service running';

  @override
  String get webStopped => 'Service stopped';

  @override
  String webUrl(String url) {
    return 'URL: $url';
  }

  @override
  String get webCopyUrl => 'Copy URL';

  @override
  String get webUrlCopied => 'URL copied';

  @override
  String webClients(int count) {
    return 'Connected devices: $count';
  }

  @override
  String webLastFile(String name) {
    return 'Last file: $name';
  }

  @override
  String get webLastFileNone => 'No file received yet.';

  @override
  String get alertsTitle => 'Smart alerts and errors';

  @override
  String get alertsSubtitle =>
      'Turning technical problems into understandable paths';

  @override
  String get alertsEmpty => 'No alerts right now.';

  @override
  String get alertsOpenPrinterDetails => 'Open printer details';

  @override
  String get alertsOpenJobs => 'Open job history';

  @override
  String get alertsOpenDetails => 'Open details';

  @override
  String get aboutTitle => 'About app and system';

  @override
  String get aboutSubtitle => 'App version and core component status';

  @override
  String get aboutAppVersion => 'App version';

  @override
  String aboutVersionValue(String version) {
    return 'TolbaPrint $version';
  }

  @override
  String get aboutVersionUnknown => 'Unknown';

  @override
  String get aboutEngine => 'Engine version';

  @override
  String get aboutEngineValue => 'Print engine embedded in the Android app';

  @override
  String get aboutFrontend => 'App frontend';

  @override
  String get aboutFrontendValue =>
      'Flutter frontend with a responsive web copy';

  @override
  String get aboutSystemLayer => 'System layer';

  @override
  String get aboutSystemLayerValue => 'Kotlin integration on Android';

  @override
  String get aboutWebService => 'Web service';

  @override
  String get aboutWebServiceValue => 'Local web service available';

  @override
  String get splashTagline => 'Smart printing with real diagnostics';

  @override
  String get splashLoadingTitle => 'Getting TolbaPrint ready';

  @override
  String get splashFailedTitle => 'Could not reach the TolbaPrint core';

  @override
  String get splashFailedHint =>
      'Real data was not loaded yet. Check the host app and try again.';

  @override
  String get onbSkip => 'Skip';

  @override
  String get onbNext => 'Next';

  @override
  String get onbFinish => 'Let\'s start';

  @override
  String get onbDiscoverTitle => 'Discover printers';

  @override
  String get onbDiscoverBody =>
      'TolbaPrint scans your network and shows only what is real — never fabricated data.';

  @override
  String get onbUnderstandTitle => 'Understand your printer';

  @override
  String get onbUnderstandBody =>
      'A clear view of your printer\'s state and true capabilities, with the source of every fact.';

  @override
  String get onbSuppliesTitle => 'Monitor ink and paper';

  @override
  String get onbSuppliesBody =>
      'Ink and tray levels straight from the printer; whatever it does not report stays unknown.';

  @override
  String get onbSettingsTitle => 'Smart print settings';

  @override
  String get onbSettingsBody =>
      'Paper, color and duplex options only when your printer truly supports them.';

  @override
  String get onbJobsTitle => 'Manage print jobs';

  @override
  String get onbJobsBody =>
      'Follow every job in real time, with failure reasons and retry options.';

  @override
  String get dashGreetingMorning => 'Good morning';

  @override
  String get dashGreetingEvening => 'Good evening';

  @override
  String get dashPrint => 'Print';

  @override
  String get dashDetails => 'Details';

  @override
  String get dashRefresh => 'Refresh';

  @override
  String get dashEmptyPrintersTitle => 'No printers yet';

  @override
  String get dashEmptyPrintersBody =>
      'Start by discovering printers on your network or add one manually.';

  @override
  String get dashDiscoverAction => 'Discover printers';

  @override
  String get dashQuickDiscover => 'Discover printer';

  @override
  String get dashQuickDiscoverSub => 'Find printers';

  @override
  String get dashQuickPrint => 'Quick print';

  @override
  String get dashQuickPrintSub => 'Pick a file now';

  @override
  String get dashQuickJobs => 'Jobs';

  @override
  String get dashQuickJobsSub => 'Track your jobs';

  @override
  String get dashStatConnected => 'Connected';

  @override
  String get dashStatUnavailable => 'Unavailable';

  @override
  String get dashStatActiveJobs => 'Active jobs';

  @override
  String get dashStatCompleted => 'Completed';

  @override
  String get dashSectionAlerts => 'Alerts';

  @override
  String get dashNoAlertsBody =>
      'Alerts will appear here when a real printer or job state raises one.';

  @override
  String get dashSectionRecentJobs => 'Recent jobs';

  @override
  String get dashStatUnknown => 'State unknown';

  @override
  String get dashNoActiveJobsTitle => 'No jobs running';

  @override
  String get dashNoActiveJobsBody =>
      'Jobs that are printing will appear here as soon as they start.';

  @override
  String get dashNoJobsTitle => 'No print jobs yet';

  @override
  String get dashNoJobsBody =>
      'Pick a file, send it to your printer, and the job will show up here.';

  @override
  String get dashStartPrintAction => 'Start printing';

  @override
  String get dashViewAll => 'View all';

  @override
  String get dashJobCompleted => 'Done';

  @override
  String get dashJobFailed => 'Failed';

  @override
  String get dashJobPrinting => 'Printing...';

  @override
  String get dashJobWaiting => 'Queued';

  @override
  String get pcStatusReady => 'Ready';

  @override
  String get pcStatusBusy => 'Busy';

  @override
  String get pcStatusUnavailable => 'Unavailable';

  @override
  String get pcStatusNeedsAttention => 'Needs attention';

  @override
  String get pcConfidenceConfirmed => 'Confirmed';

  @override
  String get pcConfidenceLikely => 'Likely';

  @override
  String get pcConfidenceInferred => 'Inferred';

  @override
  String get pcConfidenceUnavailable => 'Unavailable';

  @override
  String pcVisualIdentityRepresentative(String label) {
    return '• Representative visual identity: $label';
  }

  @override
  String pcVisualIdentityPrecise(String label) {
    return '• Precise visual identity: $label';
  }

  @override
  String catalogProvenanceInstalled(String count, String date) {
    return 'Catalog: $count models, downloaded $date';
  }

  @override
  String catalogProvenanceBundled(String count) {
    return 'Catalog: $count models that came with the app, names only';
  }

  @override
  String catalogUpdateFailedInstalled(String count, String date) {
    return 'Could not update the catalog. This phone keeps the copy it already has: $count models, downloaded $date.';
  }

  @override
  String catalogUpdateFailedBundled(String count) {
    return 'Could not download the catalog. This phone is using the copy that came with the app: $count models, names only, no specifications.';
  }

  @override
  String get catalogRetryTomorrow => 'The app will try again tomorrow.';

  @override
  String catalogRetryOnDate(String date) {
    return 'The app will try again on $date.';
  }

  @override
  String get settingsTitle => 'Settings';

  @override
  String get settingsSubtitle => 'Customize your TolbaPrint experience';

  @override
  String get settingsGroupExperience => 'Experience';

  @override
  String get settingsSimpleMode => 'Simple mode';

  @override
  String get settingsSimpleModeSub => 'Hide advanced details for beginners';

  @override
  String get settingsAppearance => 'Appearance';

  @override
  String get settingsAppearanceSub => 'Change the color scheme';

  @override
  String get settingsThemeAuto => 'Automatic';

  @override
  String get settingsThemeLight => 'Light';

  @override
  String get settingsThemeDark => 'Dark';

  @override
  String get settingsThemeAutoHint =>
      'Automatic follows your device\'s light or dark setting, and the choice stays after a restart.';

  @override
  String get settingsGroupPrinting => 'Printing & diagnostics';

  @override
  String get settingsIppPolling => 'IPP job tracking';

  @override
  String get settingsIppPollingSub =>
      'Track job status directly from the printer via IPP';

  @override
  String get settingsEventNotifications => 'Print result notifications';

  @override
  String get settingsEventNotificationsSub =>
      'Get notified when printing starts, completes, or fails';

  @override
  String get settingsSelfSignedTls => 'Allow self-signed certificates';

  @override
  String get settingsSelfSignedTlsSub =>
      'For HTTPS printers with untrusted certificates — disables certificate verification (not recommended)';

  @override
  String get settingsGroupDiscovery => 'Discovery';

  @override
  String get settingsLanDiscovery => 'Local network discovery';

  @override
  String get settingsLanDiscoverySub =>
      'Scan the network range and verify devices directly';

  @override
  String get settingsMdnsTitle => 'mDNS / Bonjour';

  @override
  String get settingsMdnsSub =>
      'Discover printers that advertise themselves on the network';

  @override
  String get settingsSnmpTitle => 'Status reading via SNMP';

  @override
  String get settingsSnmpSub =>
      'Ink and paper levels plus fault states from the printer';

  @override
  String get settingsVendorFallback => 'Vendor fallback profiles';

  @override
  String get settingsVendorFallbackSub =>
      'Apply known profiles to data-limited devices';

  @override
  String get settingsGroupBehavior => 'Print behavior & privacy';

  @override
  String get settingsAskBeforePrint => 'Ask before printing';

  @override
  String get settingsAskBeforePrintSub =>
      'Explicit confirmation before sending any job';

  @override
  String get settingsUseLastSettings => 'Reuse last settings';

  @override
  String get settingsUseLastSettingsSub =>
      'Start with the last protocol and paper options used';

  @override
  String get settingsSaveRecentFiles => 'Save recent files';

  @override
  String get settingsSaveRecentFilesSub => 'Keep a local list of recent files';

  @override
  String get settingsForegroundTasks => 'Foreground tasks';

  @override
  String get settingsForegroundTasksSub =>
      'Run print jobs with a visible lifecycle';

  @override
  String get settingsPrivacyLog => 'Privacy logs';

  @override
  String get settingsPrivacyLogSub => 'Keep sanitized diagnostic logs';

  @override
  String get settingsSecurityLock => 'Lock sensitive fields';

  @override
  String get settingsSecurityLockSub =>
      'Protect printer credentials inside the UI';

  @override
  String get settingsGroupTools => 'Tools & help';

  @override
  String get settingsSavedPrinters => 'Saved printers';

  @override
  String get settingsPrintHistory => 'Print history';

  @override
  String get settingsWebServiceTile => 'Local web service';

  @override
  String get jobFailureOpenDiagnostics => 'Open full diagnostics';

  @override
  String get settingsDiagnosticsTile => 'Advanced diagnostics';

  @override
  String get settingsHelpTile => 'Help & support';

  @override
  String get settingsGroupAi => 'AI';

  @override
  String get settingsAiAssistantTile => 'Ask about printing';

  @override
  String get settingsAiEngine => 'Analysis engine';

  @override
  String get settingsAiEngineSub => 'Powers smart diagnostic explanations';

  @override
  String get settingsOnboardingTile => 'Welcome screen';

  @override
  String get settingsOnboardingTileSub => 'Show the initial tutorial again';

  @override
  String get settingsReplayOnboarding => 'Replay';

  @override
  String settingsVersionLine(String version) {
    return 'Version $version (AI Expanded)';
  }

  @override
  String get settingsVersionPlain => 'AI Expanded';

  @override
  String get detailsNoPrinterSelected => 'No printer selected.';

  @override
  String detailsLoadFailed(String error) {
    return 'Couldn\'t load printer details: $error';
  }

  @override
  String get detailsLoadFailedGeneric => 'Couldn\'t load details.';

  @override
  String get detailsTabVisual => 'Visual panel';

  @override
  String get detailsTabSupplies => 'Supplies';

  @override
  String get detailsTabCapabilities => 'Capabilities';

  @override
  String get detailsTabExpert => 'Expert';

  @override
  String get detailsModelMatchExact => 'Exact model match';

  @override
  String get detailsModelMatchApprox => 'Approximate match';

  @override
  String get detailsVisualPanelTitle => 'Visual printer panel';

  @override
  String get detailsVisualPanelSub =>
      'Your device\'s real components on the matched model image';

  @override
  String get detailsInkTitle => 'Ink & toner';

  @override
  String get detailsInkSub => 'Reported levels only — no invented percentages';

  @override
  String get detailsTraysTitle => 'Trays & paper';

  @override
  String get detailsTraysSub => 'Only states reported by the printer';

  @override
  String get detailsCapabilitiesTitle => 'Supported printing options';

  @override
  String get detailsCapabilitiesEmpty =>
      'No capability information available right now.';

  @override
  String get detailsPaperTitle => 'Paper & consumables';

  @override
  String get detailsNetworkTitle => 'Network & connectivity data';

  @override
  String get detailsDiagnosticsTitle => 'Advanced diagnostics';

  @override
  String get detailsHistoryTitle => 'Recent jobs';

  @override
  String get detailsNoHistory => 'No previous jobs recorded.';

  @override
  String get detailsOnline => 'Online';

  @override
  String get detailsOffline => 'Offline';

  @override
  String get detailsBusy => 'Busy';

  @override
  String get detailsDegraded => 'Degraded';

  @override
  String get detailsStateUncertain => 'State uncertain';

  @override
  String get detailsInkUnknownNote =>
      'The printer didn\'t report ink levels (Unknown — no invented percentages).';

  @override
  String get detailsTrayUnknownNote =>
      'No tray data reported by the printer (Unknown).';

  @override
  String get detailsUnknownValue => 'Unknown';

  @override
  String get liveNoActiveJobsTitle => 'No active jobs';

  @override
  String get liveNoActiveJobsBody =>
      'Start your printing journey via “Quick print” on the home screen.';

  @override
  String get liveMonitoringTitle => 'Live monitoring';

  @override
  String get liveMonitoringSub => 'TolbaPrint monitors quality precisely';

  @override
  String get liveTerminalTitle => 'Job status';

  @override
  String get liveTerminalSub => 'Processing finished';

  @override
  String get liveCancelFailed => 'Couldn\'t cancel the job.';

  @override
  String get liveRetryUnavailable => 'Retry isn\'t available for this job.';

  @override
  String get liveStatPages => 'Pages';

  @override
  String liveStatPagesValue(Object printed, Object total) {
    return '$printed of $total';
  }

  @override
  String get liveStatFileType => 'File format';

  @override
  String get livePercentDone => 'done';

  @override
  String get liveSourceConfirmed => 'Confirmed by printer';

  @override
  String get liveSourceEstimated => 'Estimated';

  @override
  String get liveCancelAction => 'Cancel job';

  @override
  String get jobAdjTitle => 'Settings the printer changed';

  @override
  String get jobAdjNotRecorded => 'Not recorded for this job.';

  @override
  String get jobAdjNone => 'Nothing was changed.';

  @override
  String get jobAdjUnavailable => 'Could not read what was changed.';

  @override
  String get liveRetryAction => 'Retry';

  @override
  String get liveBackHome => 'Back to home';

  @override
  String get liveTechTitle => 'Advanced technical data';

  @override
  String get liveStatusQueued => 'Queued';

  @override
  String get liveStatusSubmitted => 'Sending to printer';

  @override
  String get liveStatusSpooling => 'Spooling';

  @override
  String get liveStatusProcessing => 'Processing data';

  @override
  String get liveStatusPrinting => 'Printing now';

  @override
  String get liveStatusPending => 'Waiting';

  @override
  String get liveStatusCompleted => 'Printing completed successfully';

  @override
  String get liveStatusFailed => 'Couldn\'t finish the job';

  @override
  String get liveStatusCancelled => 'Job was cancelled';

  @override
  String get liveStatusUnknown => 'Unknown status';

  @override
  String get liveErrUnexpected =>
      'An unexpected error occurred while printing.';

  @override
  String get liveErrTimeout =>
      'Connection timed out. The printer isn\'t responding right now.';

  @override
  String get liveErrUnreachable =>
      'The printer can\'t be reached. Make sure it\'s on the same network.';

  @override
  String get liveErrPaperJam => 'Alert: there\'s a paper jam in the printer.';

  @override
  String get liveErrPaperOut => 'The printer is asking for more paper.';

  @override
  String get liveErrLowInk => 'Ink is out or very low.';

  @override
  String get liveErrFormat =>
      'This file format isn\'t fully supported by this printer.';

  @override
  String get previewTitle => 'Document preview';

  @override
  String get previewSubtitle => 'Check every detail before printing';

  @override
  String get previewNoFileSelected => 'No file selected';

  @override
  String get previewErrorPrefix => 'Couldn\'t prepare the preview.';

  @override
  String get credClearConfirmTitle => 'Remove the saved sign-in?';

  @override
  String get credClearConfirmBody =>
      'The saved password is deleted from this device and cannot be shown or recovered afterwards. You will have to type it again to print to this printer.';

  @override
  String get credClearCancel => 'Cancel';

  @override
  String get credClearConfirm => 'Remove';

  @override
  String get sourceErrorLabel => 'Document error';

  @override
  String get sourceErrorBody =>
      'This document could not be prepared for printing.';

  @override
  String get previewNotKnownTitle => 'Document not checked yet';

  @override
  String get previewNotKnownBody =>
      'The app has not asked the core for the document state yet, so it does not show \"no file\" as a fact.';

  @override
  String get previewNoFileTitle => 'No file chosen';

  @override
  String get previewNoFileBody =>
      'Please go back and choose a file so we can show it to you.';

  @override
  String get previewChooseFile => 'Choose a file';

  @override
  String get previewNotRenderedTitle => 'Couldn\'t prepare the preview';

  @override
  String get previewNotRenderedBody =>
      'This file type is supported, but the app supplied no pages to show. You can continue to printing.';

  @override
  String get previewUnavailableTitle => 'Preview unavailable';

  @override
  String get previewUnavailableBody =>
      'This file type doesn\'t support direct rendering. You can continue to printing right away.';

  @override
  String get setupUnavailableWarning =>
      'Couldn\'t load the print settings from the app. Try again.';

  @override
  String get previewContinueToPrint => 'Continue to print';

  @override
  String previewPageOf(int current, int total) {
    return 'Page $current of $total';
  }

  @override
  String get previewPageLoadFailed => 'Couldn\'t load the page preview.';

  @override
  String get previewToggleInclude => 'Include this page in printing';

  @override
  String get previewToggleExclude => 'Exclude this page';

  @override
  String get previewCustomRangeTitle => 'Custom range selection';

  @override
  String get previewRangeLabel => 'Range';

  @override
  String get previewRangeHint => 'All or 1-3,6';

  @override
  String previewCurrentlySelected(String range) {
    return 'Currently selected: $range';
  }

  @override
  String previewSelectedCount(int count) {
    return 'Total selected: $count';
  }

  @override
  String get previewGalleryTitle => 'Page gallery';

  @override
  String previewGalleryLimited(int count) {
    return 'Only the first $count pages are shown for speed.';
  }

  @override
  String previewThumbnailPage(int page) {
    return 'Page $page';
  }

  @override
  String get previewChoosePrinter => 'Choose a printer now';

  @override
  String get setupTitle => 'Print settings';

  @override
  String get setupSubtitle => 'The last step before printing';

  @override
  String get setupLoadFailed => 'Couldn\'t load print settings.';

  @override
  String get setupFileUnspecified => 'Unspecified';

  @override
  String get setupPrinterUnspecified => 'Unspecified';

  @override
  String setupPagesCount(String value) {
    return 'Pages: $value';
  }

  @override
  String get setupPagesUnavailable => 'Unavailable';

  @override
  String get setupCopies => 'Copies';

  @override
  String get setupOrientation => 'Orientation';

  @override
  String get setupPaperSize => 'Paper size';

  @override
  String get setupPaperSource => 'Paper source (tray)';

  @override
  String get setupColorMode => 'Color';

  @override
  String get setupDuplex => 'Duplex printing';

  @override
  String get setupPagesPerSheet => 'Pages per sheet';

  @override
  String get setupQuality => 'Quality';

  @override
  String get proOptionsTitle => 'Professional options';

  @override
  String get proOptionsNoneReported =>
      'This printer did not report any professional options.';

  @override
  String get proOptionsValuesNotReported => 'Values not reported';

  @override
  String get proOptionsReadOnly =>
      'Shown as the printer reported them. Choosing them is not available yet.';

  @override
  String get proOptionResolution => 'Resolution';

  @override
  String get setupCustomRange => 'Custom page range';

  @override
  String get setupRangeHint => 'e.g. All or 1-3,6';

  @override
  String get setupAdvancedTitle => 'Advanced options';

  @override
  String get setupAdvancedSub => 'Protocol / scaling / media type';

  @override
  String get setupWarningsTitle => 'Warnings';

  @override
  String get setupBack => 'Back';

  @override
  String get setupConfirmPrint => 'Confirm printing';

  @override
  String get confirmNoPrinter => 'Choose a printer first.';

  @override
  String get confirmLoadFailed => 'Couldn\'t load the confirmation screen.';

  @override
  String get confirmTitle => 'Step 4: confirm printing';

  @override
  String get confirmSubtitle => 'Review the job summary, then tap Print';

  @override
  String get confirmSummaryTitle => 'Job summary';

  @override
  String get confirmLabelFile => 'File';

  @override
  String get confirmLabelPrinter => 'Printer';

  @override
  String get confirmLabelCopies => 'Copies';

  @override
  String get confirmLabelPages => 'Pages';

  @override
  String get confirmEditSettings => 'Edit settings';

  @override
  String get confirmSending => 'Sending…';

  @override
  String get confirmStartPrint => 'Start printing';

  @override
  String get printerStateReported => 'The printer reported:';

  @override
  String get printerStateNoAlternative =>
      'The engine reported no alternative printer.';

  @override
  String get printerStateAlternatives => 'Alternatives the engine reported:';

  @override
  String get planRecheckUnavailable =>
      'The plan could not be re-checked with the printer.';

  @override
  String get diagNoPrinter => 'No printer to diagnose yet.';

  @override
  String get diagLoadFailed => 'Couldn\'t load diagnostics.';

  @override
  String get diagLoadFailedGeneric => 'Couldn\'t load diagnostics.';

  @override
  String get diagTechnicalDetail => 'Technical detail';

  @override
  String get diagNoUserMessage => 'No simplified diagnostic message.';

  @override
  String get diagCauseUnspecified => 'Unspecified';

  @override
  String get diagTitle => 'Diagnostics';

  @override
  String get diagSubtitle => 'A direct summary of your printer\'s state';

  @override
  String get diagProblemTitle => 'What\'s the problem?';

  @override
  String diagLikelyCause(String cause) {
    return 'Likely cause: $cause';
  }

  @override
  String get diagNextStepsTitle => 'What should I do now?';

  @override
  String get diagIndicatorsTitle => 'Live status indicators';

  @override
  String get discTitle => 'Printer discovery';

  @override
  String get discSubtitle =>
      'Shows only real discovery results from the TolbaPrint core';

  @override
  String discCurrentPhase(String phase) {
    return 'Current state: $phase';
  }

  @override
  String get discMsgIdleNoPrinters =>
      'No saved printers yet. Start with discovery.';

  @override
  String get discMsgIdleHasPrinters =>
      'You have saved printers. Start discovery to look for more or to check them.';

  @override
  String get discMsgConnected => 'Connected to the TolbaPrint core.';

  @override
  String get discMsgScanDone => 'The discovery cycle finished.';

  @override
  String get discMsgScanFailed => 'The discovery cycle failed.';

  @override
  String get discMsgDisconnected => 'Could not reach the TolbaPrint core.';

  @override
  String discCurrentTarget(String target) {
    return 'Current target: $target';
  }

  @override
  String get discTargetUnavailable => 'Unavailable';

  @override
  String get discScanned => 'Devices scanned';

  @override
  String get discCandidates => 'Candidate devices';

  @override
  String get discConfirmed => 'Confirmed printers';

  @override
  String get discStartScan => 'Start a real discovery cycle';

  @override
  String get discOpenResults => 'Open discovery results';

  @override
  String get discTimelineTitle => 'Timeline';

  @override
  String get sourceTitle => 'Step 1: choose a file';

  @override
  String get sourceSubtitle =>
      'Choose a PDF or image, then continue to preview';

  @override
  String get sourceOpening => 'Opening files…';

  @override
  String get sourceChangeFile => 'Change file';

  @override
  String get sourcePickFile => 'Choose a file';

  @override
  String get sourceContinuePreview => 'Continue to preview';

  @override
  String get sourceSupportedTitle => 'Supported file types';

  @override
  String get sourceSupportedPdf => 'PDF files (multi-page)';

  @override
  String get sourceSupportedImages => 'Images (JPEG, PNG and more)';

  @override
  String get helpTitle => 'Smart help & support';

  @override
  String get helpSubtitle =>
      'Short articles, illustrations and practical steps';

  @override
  String get helpFaqOpenSub =>
      'Open a simple explanation with a technical step when needed';

  @override
  String get helpFaqStartQ => 'How do I get started?';

  @override
  String get helpFaqStartA =>
      'From the home screen tap “Discover printer” for an automatic network scan, or “Manual add” to enter the printer’s IP directly — test the connection, then save.';

  @override
  String get helpFaqMissingPrinterQ => 'Why doesn\'t my printer show up?';

  @override
  String get helpFaqMissingPrinterA =>
      'Make sure the printer and phone are on the same Wi-Fi network, keep mDNS enabled in settings, then run a new discovery cycle. Printers isolated on a guest network will not appear.';

  @override
  String get helpFaqFailedPrintQ => 'Why did my print fail?';

  @override
  String get helpFaqFailedPrintA =>
      'Open the live monitoring screen; the message shows the actual failure reason (paper jam, out of ink, lost connection) with suggested next steps.';

  @override
  String get helpFaqIppVsRawQ => 'What is the difference between IPP and RAW?';

  @override
  String get helpFaqIppVsRawA =>
      'IPP is a modern protocol that reports job status, ink levels and trays; RAW (port 9100) sends faster but provides no state details, so it is used when IPP is unavailable.';

  @override
  String get helpFaqTrayQ => 'How do I pick the right tray?';

  @override
  String get helpFaqTrayA =>
      'In print settings choose “Paper source”; only trays reported by the printer are listed, and unreported ones stay “Unknown” instead of being guessed.';

  @override
  String get helpFaqInkUnknownQ => 'Why do ink levels show “Unknown”?';

  @override
  String get helpFaqInkUnknownA =>
      'Some printers never report levels over the network or via the SNMP/IPP protocols used. TolbaPrint shows the truth only — it never invents percentages.';

  @override
  String get helpFaqConnectionQ => 'How do I keep a stable printer connection?';

  @override
  String get helpFaqConnectionA =>
      'Keep the printer and phone on the same network, reserve the printer’s IP (DHCP reservation) when possible, and enable “IPP job tracking” to catch dropouts early.';

  @override
  String get helpFaqAiQ => 'What is Ask about printing?';

  @override
  String get helpFaqAiA =>
      'After you add your own cloud key in Settings, you can ask about printer state and failures. It sends the printer\'s model, its reported state and diagnostics, the last few print attempts and the earlier messages in that chat, with network addresses removed. It separates confirmed facts from inferences and suggests practical steps.';

  @override
  String get savedTitle => 'Manage saved printers';

  @override
  String get savedSubtitle => 'Your saved and favorite printers';

  @override
  String get visualTapHint =>
      'Tap any marker to see component details. Positions follow the catalog’s device-family layout.';

  @override
  String get visualNoImageHint =>
      'No trusted matched model image — components are listed below instead of unverified positions.';

  @override
  String get visualNoModelYet =>
      'No exact model identified yet — no verified component positions (Unknown).';

  @override
  String get visualInkUnknown =>
      'The printer didn\'t report ink levels for this component (Unknown — no invented percentages).';

  @override
  String get visualTrayUnknown =>
      'The printer didn\'t report this tray (Unknown / Not Reported).';

  @override
  String get visualNoLiveData =>
      'No direct measurements for this component from the printer — description only, no invented values or states.';

  @override
  String get visualComponentId => 'Component ID';

  @override
  String get visualPositionSource => 'Positions source';

  @override
  String get visualPositionSourceValue => 'Model catalog (family layout)';

  @override
  String get visualDataSource => 'Data source';

  @override
  String get visualDataSourceLive => 'SNMP / IPP when available';

  @override
  String get visualDataSourceCatalog => 'Catalog description only';

  @override
  String get visualSubToner => 'Consumable — ink/toner level';

  @override
  String get visualSubInks => 'Consumables — reported channels';

  @override
  String get visualSubTray => 'Paper feed — state and size';

  @override
  String get visualSubManual => 'Manual feed';

  @override
  String get visualSubOutput => 'Output — no direct measurements';

  @override
  String get visualSubAdf => 'Automatic document feeder';

  @override
  String get visualSubMedia => 'Print media';

  @override
  String get visualSubGeneric => 'Discovered component';

  @override
  String get visualInkUnknownShort => 'Unknown (not reported by printer)';

  @override
  String visualTrayName(int index) {
    return 'Tray $index';
  }

  @override
  String get visualTrayOk => 'Paper available';

  @override
  String get visualTrayLow => 'Paper low';

  @override
  String get visualTrayEmpty => 'Tray empty';

  @override
  String get visualTrayUnsupported => 'Unsupported';

  @override
  String get visualTrayUnknownState => 'Unknown';

  @override
  String get visualTrayNotReported => 'Not reported by printer';

  @override
  String visualTrayLevelReported(int percent) {
    return 'Reported level: $percent%';
  }

  @override
  String visualTrayLevelNotReported(String raw) {
    return 'Level: not reported ($raw)';
  }

  @override
  String get noCatalogueAnswer =>
      'We searched the catalogue and it has no photo of this model.';

  @override
  String get catalogueUnreachable =>
      'We could not reach the catalogue, so we do not know whether a photo exists.';

  @override
  String get noPhotoAnswer =>
      'We got no answer about a photo of this model, so we do not know whether one exists.';

  @override
  String get photoUnshowable =>
      'The picture arrived, but the app could not show it.';

  @override
  String get noModelPhoto => 'No verified photo of this model';

  @override
  String get suppliesInkTitle => 'Ink & toner';

  @override
  String get suppliesTraysTitle => 'Trays & paper';

  @override
  String get suppliesDeferredTitle =>
      'States derived from the printer\'s readings';

  @override
  String get suppliesTonerStatus => 'Toner status';

  @override
  String get suppliesPaperStatus => 'Paper status';

  @override
  String get suppliesInkUnknownNote =>
      'The printer didn\'t report ink levels (Unknown — no invented percentages).';

  @override
  String get suppliesTraysUnknownNote =>
      'No tray data reported by the printer (Unknown).';

  @override
  String get suppliesUnknownValue => 'Unknown';

  @override
  String suppliesTrayLabel(int index) {
    return 'Tray $index';
  }

  @override
  String get suppliesInkBlack => 'Black';

  @override
  String get suppliesInkCyan => 'Cyan';

  @override
  String get suppliesInkMagenta => 'Magenta';

  @override
  String get suppliesInkYellow => 'Yellow';

  @override
  String get bridgeBootstrapConnecting =>
      'Initializing the real-core connection';

  @override
  String get bridgeBootstrapPreparing => 'Preparing the interface';

  @override
  String get bridgeNoPrintSource => 'No print source selected.';

  @override
  String get bridgeBootstrapLoading =>
      'Loading the actual printer and job state';

  @override
  String get bridgeBootstrapReady => 'Real data loaded from the core.';

  @override
  String bridgeBootstrapFailed(String error) {
    return 'Couldn\'t reach the core: $error';
  }

  @override
  String get bridgeConnectedMessage =>
      'The UI is connected to TolbaPrint\'s real state.';

  @override
  String bridgeLiveRefreshFailed(String error) {
    return 'Couldn\'t refresh live state: $error';
  }

  @override
  String get bridgeDiscoveryStarting => 'Running a real discovery cycle…';

  @override
  String bridgeDiscoveryStartFailed(String error) {
    return 'Failed to start discovery: $error';
  }

  @override
  String bridgePickFileFailed(String error) {
    return 'Couldn\'t pick the file: $error';
  }

  @override
  String bridgePreviewStateFailed(String error) {
    return 'Couldn\'t load preview state: $error';
  }

  @override
  String get bridgeFeatureUnavailable =>
      'This feature isn\'t available in the installed app build.';

  @override
  String get bridgeProbeNoResult =>
      'The core returned no result for the connection check.';

  @override
  String bridgeProbeFailed(String error) {
    return 'Connection check failed: $error';
  }

  @override
  String bridgeSaveSettingsFailed(String error) {
    return 'Couldn\'t save settings: $error';
  }

  @override
  String get printerMenuFavorite => 'Add to favorites';

  @override
  String get printerMenuUnfavorite => 'Remove from favorites';

  @override
  String get printerMenuSetDefault => 'Set as default printer';

  @override
  String get printerMenuUnsetDefault => 'Unset default printer';

  @override
  String get pcPrint => 'Print';

  @override
  String get pcPrintOffline =>
      'This printer is offline, so nothing is sent to it.';

  @override
  String get pcPrintNotReady =>
      'The printer has not reported that it is ready, so nothing is sent to it.';

  @override
  String get printerMenuDelete => 'Delete printer';

  @override
  String get printerMenuRescan => 'Rescan printer';

  @override
  String get printerMenuPrintTestPage => 'Print test page';

  @override
  String get printerMenuShare => 'Share';

  @override
  String get printerMenuDetails => 'Details';

  @override
  String get printerDeleteConfirmTitle => 'Delete this printer?';

  @override
  String get printerDeleteConfirmBody =>
      'The printer and its saved settings will be removed from the app. You can rediscover it later.';

  @override
  String get printerRescanSuccess => 'Printer rescanned.';

  @override
  String get printerTestPageSent => 'Test page sent to the printer.';

  @override
  String get manualAddSave => 'Save printer';

  @override
  String get manualAddSaving => 'Saving…';

  @override
  String get manualAddSaved => 'Printer saved successfully.';

  @override
  String get manualAddSaveFailed => 'Couldn\'t save the printer.';

  @override
  String get manualAddProbeResult => 'Probe result';

  @override
  String get exportTitle => 'Export data';

  @override
  String get importTitle => 'Import data';

  @override
  String get exportKindPrintersJson => 'Printers (JSON)';

  @override
  String get exportKindJobsCsv => 'Jobs (CSV)';

  @override
  String get exportKindJobsJson => 'Jobs (JSON)';

  @override
  String get exportKindJobsHtml => 'Jobs (HTML)';

  @override
  String get exportKindBackup => 'Full backup';

  @override
  String exportSuccess(String path) {
    return 'Exported to: $path';
  }

  @override
  String get exportFailed => 'Couldn\'t export the log.';

  @override
  String importSuccess(int count) {
    return 'Imported $count items.';
  }

  @override
  String importFailed(String error) {
    return 'Import failed: $error';
  }

  @override
  String get apiKeyTitle => 'AI API key';

  @override
  String get apiKeySubtitle =>
      'Enter your analysis provider key to enable smart explanations';

  @override
  String get saveKey => 'Save key';

  @override
  String get clearKey => 'Clear key';

  @override
  String get keyStatusSet => 'Key saved';

  @override
  String get keyStatusMissing => 'No key saved';

  @override
  String keyMaskedPreview(String preview) {
    return 'Current key: $preview';
  }

  @override
  String get keySavedMessage => 'Key saved.';

  @override
  String get keyClearedMessage => 'Key cleared.';

  @override
  String get webStart => 'Start service';

  @override
  String get webStop => 'Stop service';

  @override
  String get webStateRunning => 'Running';

  @override
  String get webStateStopped => 'Stopped';

  @override
  String get webUrlLabel => 'URL';

  @override
  String get webPortLabel => 'Port';

  @override
  String get webPairingHint =>
      'Open the URL on any device on the same Wi-Fi network to print files from its browser.';

  @override
  String get webRefreshFailed => 'Couldn\'t refresh the service state.';

  @override
  String get webStartFailed => 'Couldn\'t start the service.';

  @override
  String get webStopFailed => 'Couldn\'t stop the service.';

  @override
  String get pviApproximatePosition => 'Approximate position';

  @override
  String get pviRepresentativeImage => 'Representative image';

  @override
  String get pviDataQualityDocumented => 'Documented data';

  @override
  String get pviDataQualityRegional => 'Regional data';

  @override
  String get pviDataQualityGeneric => 'Generic data';

  @override
  String get pviNotReported => 'Not reported';

  @override
  String get pviUnknown => 'Unknown';

  @override
  String get pviLayoutUnknown => 'Layout unknown';

  @override
  String get pviComponentDetails => 'Component details';

  @override
  String get pviAdvancedMode => 'Advanced mode';

  @override
  String get pviDataSourceLabel => 'Data source';

  @override
  String pviLastUpdated(String value) {
    return 'Last updated: $value';
  }

  @override
  String get pviMatchConfidence => 'Match confidence';

  @override
  String get pviPartNumber => 'Part number';

  @override
  String get stageSubnet => 'Subnet scan';

  @override
  String get stageMdns => 'mDNS scan';

  @override
  String get stageWifiDirect => 'Wi-Fi Direct';

  @override
  String get stageBluetooth => 'Bluetooth';

  @override
  String get stageUsb => 'USB';

  @override
  String get stageHardening => 'Adaptive hardening';

  @override
  String get stageEnrichment => 'Identity enrichment';

  @override
  String get stageStatePending => 'Pending';

  @override
  String get stageStateRunning => 'Running';

  @override
  String get stageStateCompleted => 'Completed';

  @override
  String get stageStateFailed => 'Failed';

  @override
  String get stageStateSkipped => 'Skipped';

  @override
  String stageDevicesFound(int count) {
    return '$count devices';
  }

  @override
  String get severityInfo => 'Info';

  @override
  String get severityWarning => 'Warning';

  @override
  String get severityCritical => 'Critical';

  @override
  String get jobsDeleteJob => 'Delete job';

  @override
  String get jobsClearJobs => 'Clear history';

  @override
  String get jobsConfirmDeleteJob =>
      'This job will be permanently removed from the history.';

  @override
  String get jobsConfirmClearJobs =>
      'All jobs will be permanently cleared from the history.';

  @override
  String get jobsDeleteSuccess => 'Job deleted.';

  @override
  String jobsExplanationCanceledAfterData(String bytes) {
    return 'The send was cancelled after $bytes bytes reached the printer, so part of the job may have printed. Check the printer before trying again.';
  }

  @override
  String jobsClearSuccess(int count) {
    return 'Cleared $count jobs.';
  }

  @override
  String get jobsDeleteFailed => 'Couldn\'t delete the job.';

  @override
  String get jobsRetryDisabledReason =>
      'Retry isn\'t available for this job in its current state.';

  @override
  String get dashDefaultPrinter => 'Default printer';

  @override
  String get dashActiveJobsTitle => 'Active jobs';

  @override
  String get dashRecentJobsTitle => 'Recent jobs';

  @override
  String get genericCancel => 'Cancel';

  @override
  String get genericConfirm => 'Confirm';

  @override
  String get genericDelete => 'Delete';

  @override
  String get genericSave => 'Save';

  @override
  String get genericRetry => 'Retry';

  @override
  String get genericClose => 'Close';

  @override
  String get genericLoading => 'Loading…';

  @override
  String get genericRefresh => 'Refresh';

  @override
  String get genericCopy => 'Copy';

  @override
  String get genericCopied => 'Copied';

  @override
  String get genericUnknown => 'Unknown';

  @override
  String get genericUnavailable => 'Unavailable';

  @override
  String get genericNotReported => 'Not reported';

  @override
  String get genericShare => 'Share';

  @override
  String get presetsTitle => 'Printer presets';

  @override
  String get presetsUnavailable => 'Could not read this printer\'s presets.';

  @override
  String get presetsUnknown =>
      'Can\'t tell for this printer: its capabilities are unknown.';

  @override
  String get presetsFits => 'Fits this printer';

  @override
  String get presetsRefused => 'Not for this printer:';

  @override
  String get presetsApplies => 'Applies as saved';

  @override
  String get presetsAdjusted => 'Applied with changes:';

  @override
  String get presetsAdjustmentsNotReported =>
      'The printer did not say what it changed.';

  @override
  String get presetsStoredTitle => 'My saved presets';

  @override
  String get presetsNoneStored => 'No saved presets for this printer yet.';

  @override
  String get presetsApply => 'Apply';

  @override
  String get setupValidationBlocked =>
      'The printer cannot print these settings:';

  @override
  String get setupValidationNotChecked =>
      'These settings could not be checked with the printer, so printing is held.';

  @override
  String setupCheckedCaption(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count settings',
      one: '1 setting',
    );
    return 'Checked $_temp0 against this printer.';
  }

  @override
  String get setupCheckedNone =>
      'No setting could be checked against this printer.';

  @override
  String setupNotCheckedCaption(int count) {
    String _temp0 = intl.Intl.pluralLogic(
      count,
      locale: localeName,
      other: '$count settings',
      one: '1 setting',
    );
    return 'This printer did not report $_temp0, so they were not checked.';
  }

  @override
  String get webHttpWarning =>
      'This service uses plain HTTP, not HTTPS. Turn it on only on a Wi-Fi network you trust. Anyone on the same network can reach it, and a pairing code is needed to use it.';

  @override
  String get discoveryNoneYetTitle => 'No printers found yet';

  @override
  String get continueNeedsPrinter =>
      'Choose a printer from the list to continue.';

  @override
  String get sharedIntakeTitle => 'A file was shared to TolbaPrint';

  @override
  String get sharedIntakeOpen => 'Open to print';

  @override
  String get sharedIntakeDismiss => 'Dismiss';

  @override
  String get sharedIntakeFailed => 'The shared file could not be opened.';

  @override
  String sharedIntakeFirstOnly(int count) {
    return '$count files were shared. Only the first one opens.';
  }

  @override
  String get navPresets => 'Presets';

  @override
  String get presetsScreenTitle => 'Presets';

  @override
  String get presetsScreenSubtitle =>
      'Ready-made and saved settings for the selected printer.';

  @override
  String get presetsNoPrinterTitle => 'No printer selected';

  @override
  String get presetsNoPrinterBody =>
      'Pick a printer first. Presets are listed per printer.';

  @override
  String get jobDetailsTitle => 'Job details';

  @override
  String get jobDetailsOpenTooltip => 'Job details';

  @override
  String get jobDetailsNotRecorded => 'Not recorded';

  @override
  String get jobDetailsNone => 'No details were reported for this job.';

  @override
  String get jobDetailsNoJobTitle => 'No job selected';

  @override
  String get jobDetailsNoJobBody =>
      'Open a job from the jobs list to see its details.';

  @override
  String get jobDetailsOpenLive => 'Open live monitor';

  @override
  String get settingsModeSimpleNote =>
      'Simple mode shows the main options and fills in the printer\'s defaults for you.';

  @override
  String get settingsModeAdvancedNote =>
      'Advanced mode adds protocol, media type, scaling and technical details. It uses the same data as Simple mode.';

  @override
  String get discoveryCovJoin => ', ';

  @override
  String discoveryCovHosts(String hosts) {
    return '$hosts addresses';
  }

  @override
  String discoveryCovRange(String range) {
    return 'range $range';
  }

  @override
  String get discoveryCovSweptTitle =>
      'No printer was found in the range that was searched';

  @override
  String discoveryCovSweptBody(String covered) {
    return 'Searched: $covered. No printer answered.';
  }

  @override
  String get discoveryCovSweptBodyBare =>
      'The search finished and no printer answered.';

  @override
  String get discoveryCovPartialTitle =>
      'Partial search: this does not mean there are no printers';

  @override
  String discoveryCovPartialOnly(String covered) {
    return 'Only searched: $covered.';
  }

  @override
  String discoveryCovPartialOnlyOf(String covered, String length) {
    return 'Only searched: $covered of a /$length network.';
  }

  @override
  String get discoveryCovPartialUnreported =>
      'How much was searched was not reported.';

  @override
  String get discoveryCovPartialTimeout =>
      'The search stopped before it finished because its time ran out.';

  @override
  String get discoveryCovPartialRest =>
      'The rest of the network was not searched.';

  @override
  String get discoveryCovUnavailTitle => 'No search was started';

  @override
  String get discoveryCovUnavailBody =>
      'No attempt was made, so there is no result. Check that the device is on a network, then try again.';

  @override
  String get discoveryCovRefusedTitle =>
      'The search did not start because the range was refused';

  @override
  String discoveryCovRefusedBody(String range) {
    return 'No address was searched because the range $range was not accepted. Correct the range, then try again.';
  }

  @override
  String get discoveryCovRefusedBodyBare =>
      'No address was searched because the range supplied was not accepted. Correct the range, then try again.';

  @override
  String get discoveryCovMobileDataTitle => 'No local network to search';

  @override
  String get discoveryCovMobileDataBody =>
      'The phone is on mobile data, so there is no local network to search. Connect to Wi-Fi, then try again.';

  @override
  String get discoveryCovIpv6OnlyTitle =>
      'This network has no IPv4 address to search';

  @override
  String get discoveryCovIpv6OnlyBody =>
      'This network gives the phone an IPv6 address only, and the search uses IPv4. Connect to a network that hands out an IPv4 address, then try again.';

  @override
  String get discoveryCovVpnOnlySuffix =>
      'This is the VPN\'s network, not the local one.';

  @override
  String get discoveryCovHotspotSuffix =>
      'This network is the hotspot this phone is providing.';

  @override
  String get discoveryCovSrcOverride => 'This range is one you set.';

  @override
  String get discoveryCovSrcStored => 'This range was saved earlier.';

  @override
  String get discoveryCovSrcDerived =>
      'This range was taken from the current Wi-Fi network.';

  @override
  String get modelPhotoNotYetTitle =>
      'NOT AVAILABLE YET: NOT A REAL IDENTIFICATION';

  @override
  String get modelPhotoNotYetBody =>
      'There is no model image database yet, so this feature identifies nothing. No result on this screen is a real identification.';

  @override
  String get modelPhotoCapture => 'Photograph the device';

  @override
  String get modelPhotoWorking => 'Working...';

  @override
  String get modelPhotoNoCamera =>
      'Camera capture is not connected in this build.';

  @override
  String modelPhotoCaptured(int bytes) {
    return 'Photo captured ($bytes bytes)';
  }

  @override
  String modelPhotoError(String detail) {
    return 'Could not identify the device from the photo: $detail';
  }

  @override
  String get modelPhotoNoMatch => 'No candidate models matched this photo.';

  @override
  String get modelPhotoNothingIdentified =>
      'Nothing was identified. This screen does not determine the model.';

  @override
  String get sectionsMore => 'More';

  @override
  String get sectionsSheetTitle => 'All sections';

  @override
  String get bandConfirmedPrinter => 'Confirmed printer';

  @override
  String get bandPrinterCandidate => 'Possible device';

  @override
  String get bandUnknownDevice => 'Unknown device';

  @override
  String get notAPrinter => 'Not a printer';

  @override
  String confirmModelTitle(String name, String model) {
    return 'Is $name a $model?';
  }

  @override
  String get confirmModelSubtitle =>
      'Confirming saves this model to this printer only.';

  @override
  String get confirmModelCancel => 'Cancel';

  @override
  String get confirmModelConfirm => 'Confirm';

  @override
  String get confirmModelSaving => 'Saving…';

  @override
  String get confirmModelRefusedNotShown =>
      'The model can only be set from a suggestion the recognition screen showed.';

  @override
  String get confirmModelRefusedNotACandidate =>
      'The chosen model was not among the suggestions the screen showed; scan again and pick one of them.';

  @override
  String confirmModelRefusedOther(String code) {
    return 'The printer refused this model ($code).';
  }

  @override
  String get confirmModelRefusedUnknown =>
      'The printer refused this model, and it did not say why.';

  @override
  String findingMediaSizeMessage(String size) {
    return 'This printer does not support $size paper.';
  }

  @override
  String get findingMediaSizeFixOther => 'Choose a different paper size.';

  @override
  String findingMediaSizeFixList(String sizes) {
    return 'Choose one of these sizes: $sizes.';
  }

  @override
  String findingTrayMessage(String tray) {
    return 'This printer has no tray called \"$tray\".';
  }

  @override
  String get findingTrayFixAuto => 'Choose the automatic tray.';

  @override
  String findingTrayFixList(String trays) {
    return 'Choose one of these trays: $trays.';
  }

  @override
  String get findingColourMessage =>
      'This printer prints in black and white only.';

  @override
  String get findingColourFix =>
      'Choose black and white, or choose a colour printer.';

  @override
  String get findingDuplexMessage =>
      'This printer does not print on both sides.';

  @override
  String get findingDuplexFix =>
      'Turn duplex off, or print the odd pages and then the even pages by hand.';

  @override
  String findingFinishingMessage(String finishing) {
    return 'This printer does not support $finishing finishing.';
  }

  @override
  String findingFinishingFix(String finishing) {
    return 'Turn $finishing off, or print without finishing.';
  }

  @override
  String findingCopiesMessage(int max, int copies) {
    String _temp0 = intl.Intl.pluralLogic(
      max,
      locale: localeName,
      other: '$max copies',
      one: '1 copy',
    );
    String _temp1 = intl.Intl.pluralLogic(
      copies,
      locale: localeName,
      other: '$copies copies',
      one: '1 copy',
    );
    return 'This printer takes at most $_temp0 at a time, and this job asks for $_temp1.';
  }

  @override
  String findingCopiesFix(int max) {
    String _temp0 = intl.Intl.pluralLogic(
      max,
      locale: localeName,
      other: '$max copies',
      one: '1 copy',
    );
    return 'Lower the copy count to $_temp0, or send the job more than once.';
  }

  @override
  String findingColourPagesMessage(int colourPages) {
    String _temp0 = intl.Intl.pluralLogic(
      colourPages,
      locale: localeName,
      other: '$colourPages colour pages will print in black and white.',
      one: '1 colour page will print in black and white.',
      zero: 'No colour pages will print in black and white.',
    );
    return '$_temp0';
  }

  @override
  String get findingColourPagesFix =>
      'Choose colour printing if you want the colours.';

  @override
  String findingFileSizeMessage(String known, String size) {
    return 'The file\'s page size ($known) differs from the paper you chose ($size).';
  }

  @override
  String get findingFileSizeFix =>
      'Choose paper that matches the file, or turn on fit to page.';

  @override
  String get finishingStaple => 'Staple';

  @override
  String get finishingPunch => 'Punch';

  @override
  String get finishingBind => 'Bind';

  @override
  String get finishingSaddleStitch => 'Saddle stitch';

  @override
  String get finishingEdgeStitch => 'Edge stitch';

  @override
  String get finishingFold => 'Fold';

  @override
  String get finishingTrim => 'Trim';

  @override
  String get finishingBooklet => 'Booklet';

  @override
  String get confirmModelRefusedModelEmpty => 'No model was chosen.';

  @override
  String get confirmModelRefusedReadFailed => 'Could not read the device.';

  @override
  String get confirmModelRefusedNotFound => 'This device is no longer saved.';

  @override
  String get confirmModelRefusedWriteFailed => 'The model could not be saved.';

  @override
  String get confirmModelRefusedReadbackFailed =>
      'Could not confirm the saved model.';

  @override
  String get confirmModelRefusedReadbackMissing =>
      'The device vanished after saving.';

  @override
  String get confirmModelRefusedReadbackMismatch =>
      'The app did not keep the chosen model.';

  @override
  String get planLinePrinter => 'Printer';

  @override
  String get planLineTray => 'Paper tray';

  @override
  String get planLineMediaSize => 'Paper size';

  @override
  String get planLineMediaType => 'Paper type';

  @override
  String get planLineColour => 'Colour';

  @override
  String get planLineQuality => 'Quality';

  @override
  String get planLineDuplex => 'Two-sided';

  @override
  String get planLineFinishing => 'Finishing';

  @override
  String get planLineCopies => 'Copies';

  @override
  String get planLinePages => 'Pages';

  @override
  String get planLineMargin => 'Margins';

  @override
  String get planLineScaling => 'Scaling';

  @override
  String get planValueNotChosen => 'Not chosen';

  @override
  String get planValueYes => 'Yes';

  @override
  String get planValueNo => 'No';

  @override
  String get planColourColour => 'Colour';

  @override
  String get planColourMono => 'Black and white';

  @override
  String get planQualityDraft => 'Draft';

  @override
  String get planQualityNormal => 'Normal';

  @override
  String get planQualityHigh => 'High';

  @override
  String get planFinishingNone => 'None';

  @override
  String get planPagesAllUnknown => 'All pages (count unknown)';

  @override
  String get planPagesNone => 'No pages selected';

  @override
  String planPagesAll(String total) {
    return 'All pages ($total)';
  }

  @override
  String planPagesMore(String listed, String count) {
    return '$listed… ($count pages)';
  }

  @override
  String planMarginMm(String mm) {
    return '$mm mm';
  }

  @override
  String get planScalingFit => 'Fit to page';

  @override
  String get planScalingFill => 'Fill the page';

  @override
  String get planScalingActual => 'Actual size';
}
