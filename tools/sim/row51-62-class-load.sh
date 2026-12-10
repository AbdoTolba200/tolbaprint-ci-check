#!/usr/bin/env bash
# Isolated 51.62 observer. Other tests can instantiate a candidate and contaminate ART.
set -euo pipefail
test_apk=$(find app/build/outputs/apk/androidTest/debug -name '*x86_64*.apk' -print -quit)
if [ -z "$test_apk" ]; then
  test_apk=$(find app/build/outputs/apk/androidTest/debug -name 'app-debug-androidTest.apk' -print -quit)
fi
test -n "$test_apk"
timeout 60 adb install -r "$test_apk"
mkdir -p app/build/outputs/row51-62
run_probe() {
  local method="$1" label="$2" probe rc=0
  probe="app/build/outputs/row51-62/$label.txt"
  timeout 10 adb shell am force-stop com.mtolba.printerhubpro || return 1
  timeout 150 adb shell am instrument -w -r \
    -e class "com.mtolba.printerhubpro.acceptance.Row51_62FrameworkClassLoadTest#$method" \
    -e row5162Isolated true \
    com.mtolba.printerhubpro.test/androidx.test.runner.AndroidJUnitRunner > "$probe" 2>&1 || rc=$?
  cat "$probe"
  {
    printf '### 51.62: %s\n\n' "$label"
    grep -E 'ROW51_62 |BLOCKED 51\.62' "$probe" || true
    if ! grep -Fq 'ROW51_62 RESULT' "$probe"; then
      printf '\nNo completed measurement (adb exit %s); a checkpoint not reached is not evidence of absence.\n' "$rc"
    fi
    echo
  } >> "$GITHUB_STEP_SUMMARY"
  [ "$rc" -eq 0 ] && grep -Fq 'ROW51_62 RESULT' "$probe" && grep -Fq 'OK (1 test)' "$probe"
}
rc=0
run_probe observeFrameworkClassLoads android-discovery || rc=1
run_probe observeAppPrintEntryClassLoads app-print-entry || rc=1
exit "$rc"
