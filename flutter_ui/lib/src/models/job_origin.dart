import 'app_models.dart';

/// Where a job came from, as the host recorded it (`JobOrigin` on the host side).
///
/// A job can arrive through the Android print service: another app's print dialog (Word, a browser, a mail app)
/// spools the document, the user picks this app's printer there, and the job lands in this app's queue. The
/// gesture that approved that job was the other app's Print button, not this app's confirm screen, so the row
/// says where it came from.
const String jobOriginApp = 'app';
const String jobOriginPrintService = 'print_service';

/// True only for a job the host recorded as coming from another app's print dialog. Every other value - 'app',
/// empty, or one a newer host writes and this build does not know - is not this fact, and the row draws nothing.
bool jobCameFromAnotherAppsPrintDialog(JobVm job) =>
    job.origin.trim() == jobOriginPrintService;
