#!/usr/bin/env bash
# Prove the mirror gate refuses, so nobody has to trust tools/mirror-allow.txt by reading it.
#
# A gate that has only ever been seen to pass is not evidence of anything: the exclusion list it
# replaced passed every run while two .docx specifications sat in the public repo. So this builds two
# throwaway repositories - a private "branch" and a "mirror" - and asserts both directions:
#   - the copy step's own rule keeps app source and refuses a spec, a foreign project and a stray file;
#   - the gate passes a clean mirror, and FAILS a mirror that holds a file which exists on both sides
#     but is not allowed to be published (the exact shape the old gate waved through);
#   - the gate FAILS when an allowed file is missing from the mirror, and when a shared file drifted.
#
# Usage: tools/mirror-gate-selftest.sh        (exit 0 = every case behaved)
set -u
HERE=$(cd "$(dirname "$0")" && pwd)
ALLOW="$HERE/mirror-allow.txt"
HELPER="$HERE/mirror-publishable.py"
GATE="$HERE/mirror-sync.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
BRANCH="$TMP/branch"
MIRROR="$TMP/mirror"
pass=0
fail=0
ok()   { echo "  PASS $1"; pass=$((pass + 1)); }
bad()  { echo "  FAIL $1"; fail=$((fail + 1)); }

# git has no global quiet flag: silence the success chatter, keep anything on stderr visible.
git_q() { git -C "$1" -c user.email=t@example.com -c user.name=t "${@:2}" >/dev/null; }

# A branch tree with real source, the gate's own files, and three kinds of thing that must never be
# published: a spec document, a foreign PHP project, and an internal report.
mkdir -p "$BRANCH/app/src/main" "$BRANCH/tools" "$BRANCH/remote_nitg/app" "$BRANCH/docs"
printf 'class A\n' > "$BRANCH/app/src/main/A.kt"
printf 'plugins {}\n' > "$BRANCH/build.gradle"
cp "$ALLOW" "$HELPER" "$GATE" "$BRANCH/tools/"
printf 'PK-spec\n' > "$BRANCH/TolbaPrint_Master_Specification.docx"
printf '<?php // not his code\n' > "$BRANCH/remote_nitg/app/auth.php"
printf '# internal audit\n' > "$BRANCH/docs/AUDIT_REPORT.md"
git_q "$BRANCH" init
git_q "$BRANCH" add -A
git_q "$BRANCH" commit -m branch

# The copy step's decision: what the allowlist publishes, and what it refuses.
published=$(cd "$BRANCH" && git ls-files | python3 "$HELPER" "$ALLOW")
refused=$(cd "$BRANCH" && git ls-files | python3 "$HELPER" "$ALLOW" --refused)
echo "copy step publishes: $(echo "$published" | tr '\n' ' ')"
echo "copy step refuses:   $(echo "$refused" | tr '\n' ' ')"
echo "$published" | grep -qx 'app/src/main/A.kt' && ok "copy step keeps app source" || bad "copy step dropped app source"
echo "$published" | grep -qx 'build.gradle' && ok "copy step keeps the build file" || bad "copy step dropped the build file"
echo "$published" | grep -q 'docx' && bad "copy step published a .docx" || ok "copy step refuses a .docx"
echo "$published" | grep -q 'remote_nitg' && bad "copy step published the foreign project" || ok "copy step refuses remote_nitg/"
echo "$published" | grep -q 'docs/' && bad "copy step published docs/" || ok "copy step refuses docs/"
echo "$refused" | grep -qx 'TolbaPrint_Master_Specification.docx' && ok "copy step names the spec as refused" || bad "copy step did not name the spec as refused"

# A clean mirror: only the published paths, committed, clean worktree.
mkdir -p "$MIRROR"
git_q "$MIRROR" init
for f in $published; do mkdir -p "$MIRROR/$(dirname "$f")"; cp "$BRANCH/$f" "$MIRROR/$f"; done
mkdir -p "$MIRROR/.github/workflows"
printf 'name: mirror\n' > "$MIRROR/.github/workflows/ci-mirror.yml"
git_q "$MIRROR" add -A
git_q "$MIRROR" commit -m mirror

out=$("$GATE" "$BRANCH" "$MIRROR" 2>&1); rc=$?
echo "$out" | sed 's/^/    | /'
[ $rc -eq 0 ] && echo "$out" | grep -q '^SYNC OK' && ok "clean mirror passes the gate" || bad "clean mirror did not pass the gate (exit $rc)"

# Case: a file present on BOTH sides that the mirror may not publish. The old gate compared path sets
# and hashes only, so this exact shape passed and went public.
cp "$BRANCH/TolbaPrint_Master_Specification.docx" "$MIRROR/TolbaPrint_Master_Specification.docx"
git_q "$MIRROR" add -A
git_q "$MIRROR" commit -m "leak the spec"
out=$("$GATE" "$BRANCH" "$MIRROR" 2>&1); rc=$?
echo "$out" | sed 's/^/    | /'
[ $rc -ne 0 ] && ok "gate refuses a spec that is on both sides (exit $rc)" || bad "gate PASSED a spec present on both sides"
echo "$out" | grep -q 'VIOLATION TolbaPrint_Master_Specification.docx' && ok "gate names the spec as the violation" || bad "gate did not name the leaked spec"
git_q "$MIRROR" rm -q --cached TolbaPrint_Master_Specification.docx
rm -f "$MIRROR/TolbaPrint_Master_Specification.docx"
git_q "$MIRROR" commit -m "drop the spec"

# Case: an allowed branch file missing from the mirror - an incomplete copy must not pass either.
rm -f "$MIRROR/app/src/main/A.kt"
git_q "$MIRROR" add -A
git_q "$MIRROR" commit -m "drop a source file"
out=$("$GATE" "$BRANCH" "$MIRROR" 2>&1); rc=$?
[ $rc -ne 0 ] && ok "gate refuses an incomplete mirror (exit $rc)" || bad "gate PASSED an incomplete mirror"
mkdir -p "$MIRROR/app/src/main"
cp "$BRANCH/app/src/main/A.kt" "$MIRROR/app/src/main/A.kt"
git_q "$MIRROR" add -A
git_q "$MIRROR" commit -m "restore"

# Case: the same path with different bytes.
printf 'class A // drifted\n' > "$MIRROR/app/src/main/A.kt"
git_q "$MIRROR" add -A
git_q "$MIRROR" commit -m "drift"
out=$("$GATE" "$BRANCH" "$MIRROR" 2>&1); rc=$?
[ $rc -ne 0 ] && ok "gate refuses content drift (exit $rc)" || bad "gate PASSED content drift"

echo
echo "mirror gate self-test: $pass passed, $fail failed"
[ "$fail" -eq 0 ] || exit 1
