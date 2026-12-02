import 'package:flutter/widgets.dart';

import 'arabic_dialect.dart';

/// Add to a State so it rebuilds when the Arabic wording changes (the user
/// picks another dialect, or Auto learns one from typed text).
mixin DialectRebuild<T extends StatefulWidget> on State<T> {
  void _onDialectChanged() {
    if (mounted) setState(() {});
  }

  @override
  void initState() {
    super.initState();
    DialectState.addListener(_onDialectChanged);
  }

  @override
  void dispose() {
    DialectState.removeListener(_onDialectChanged);
    super.dispose();
  }
}
