#!/usr/bin/env bash
# Run only the listed missing scenarios from a digest-pinned private Android test kit.
set -euo pipefail
umask 077
export GNUPGHOME="$RUNNER_TEMP/job-key"
export RUN="$RUNNER_TEMP/result"
export WS02_CASES="cancelAdf dropAdf multi protected article"
export PYTHONDONTWRITEBYTECODE=1
ref="codex/ws02-input-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
remote="https://github.com/$GITHUB_REPOSITORY.git"
echo "Waiting for the encrypted job input on $ref"
for _ in {1..120}; do
  if git ls-remote --exit-code "$remote" "refs/heads/$ref" >/dev/null; then break; fi
  sleep 7
done
git clone --quiet --no-tags -b "$ref" --depth 1 "$remote" "$RUNNER_TEMP/transport"
cat "$RUNNER_TEMP/transport"/part-* | gpg --batch --quiet --decrypt > bundle.tgz
# Never unpack an input supplied by another source.
sha256sum -c gap-kit.sha256
export GNUPGHOME="$RUNNER_TEMP/output-key"
mkdir -m 700 "$GNUPGHOME"
gpg --batch --import evidence-recipient.asc
recipient=$(gpg --batch --with-colons --list-keys | awk -F: '$1=="fpr" {print $10; exit}')
test -n "$recipient"
mkdir -m 700 "$RUNNER_TEMP/kit"
tar -xzf bundle.tgz -C "$RUNNER_TEMP/kit"
cd "$RUNNER_TEMP/kit"
sha256sum --quiet -c INPUT.sha256
# Replace the one-shot route probe before Android instrumentation. Preserve the
# original launcher in the private kit so the route adjustment can be audited.
grep -q '^adb shell .*ip -4 route get 10.0.2.2' docs/ws02/gaps.sh
sed '/^adb shell .*ip -4 route get 10.0.2.2/c\bash "$GITHUB_WORKSPACE/wait-for-wifi.sh" > "$a/guest.txt" 2>&1' docs/ws02/gaps.sh > launch.sh
status=0
bash launch.sh --reuse "$PWD/apks" >"$RUNNER_TEMP/android.log" 2>&1 || status=$?
mkdir -p "$RUN"
mv "$RUNNER_TEMP/android.log" "$RUN/android.log"
cp INPUT.sha256 REVISION launch.sh "$GITHUB_WORKSPACE/wait-for-wifi.sh" "$RUN/"
cd "$RUN"
printf '%s\n' "$GITHUB_SHA" "$GITHUB_RUN_ID" "$GITHUB_RUN_ATTEMPT" "$status" > run.txt
find . -type f ! -name '*.apk' ! -name 'EVIDENCE.*' -print0 | sort -z | xargs -0 sha256sum > EVIDENCE.tmp
mv EVIDENCE.tmp EVIDENCE.sha256
sha256sum --quiet -c EVIDENCE.sha256
tar --exclude='*.apk' -czf - . | gpg --batch --trust-model always --recipient "$recipient" --compress-algo none --encrypt -o "$RUNNER_TEMP/evidence.gpg"
test -s "$RUNNER_TEMP/evidence.gpg"
echo "Private evidence sealed. Android check exit code $status"
exit "$status"
