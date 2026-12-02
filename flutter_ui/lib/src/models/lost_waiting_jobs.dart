/// A print that was waiting in the engine's queue and was NOT sent
/// (`getLostWaitingJobs`). Nothing was sent, so there is no duplicate risk.
class LostWaitingJobVm {
  const LostWaitingJobVm({required this.id, required this.printerId, required this.kind});
  final String id;
  final String printerId;
  final String kind;

  static List<LostWaitingJobVm> listFromMap(Map<dynamic, dynamic>? map) {
    if (map == null || map['ok'] == false) return const [];
    final items = map['items'];
    if (items is! List) return const [];
    return [
      for (final i in items)
        if (i is Map && '${i['id'] ?? ''}'.isNotEmpty)
          LostWaitingJobVm(
            id: '${i['id']}',
            printerId: '${i['printerId'] ?? ''}',
            kind: '${i['kind'] ?? ''}',
          ),
    ];
  }
}

/// Notice wording, ar/en. The count is written as digits to avoid plural
/// grammar differences; the sentence meaning is the same in both languages.
String lostWaitingJobsMessage(String lang, int count, {List<String> printers = const []}) {
  // Name what was lost: a count alone gives the user nothing to reprint.
  final names = printers.where((p) => p.trim().isNotEmpty).join('، ');
  final namesEn = printers.where((p) => p.trim().isNotEmpty).join(', ');
  if (lang == 'ar') {
    final where = names.isEmpty ? '' : ' على: $names';
    return 'عدد المهام التي كانت في الانتظار ولم تُرسل: $count$where. اطبعها مرة أخرى. لم يُرسل شيء، فلا خطر من تكرار الطباعة.';
  }
  final where = namesEn.isEmpty ? '' : ' on $namesEn';
  return count == 1
      ? '1 print was waiting$where and was not sent. Print it again. Nothing was sent, so there is no risk of a duplicate.'
      : '$count prints were waiting$where and were not sent. Print them again. Nothing was sent, so there is no risk of duplicates.';
}

String lostWaitingJobsDismissLabel(String lang) => lang == 'ar' ? 'حسناً' : 'Got it';
