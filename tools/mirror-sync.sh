#!/usr/bin/env bash
# Prove the mirror is a copy of the branch before pushing either.
#
# The rule is a WHITELIST, not a list of exclusions. The mirror is PUBLIC, so it publishes app
# source and tooling and nothing else: a path may exist there only when tools/mirror-allow.txt
# lists it. The exclusion list this replaced named a few prefixes and root .md/.txt, and two
# .docx specifications, a foreign PHP project and a pass bundle went public because nobody had
# thought of those file kinds. A whitelist cannot be surprised by a kind it has never seen.
#
# Two checks, and they answer different questions:
#   1. path sets: every path the mirror publishes is allowed, and every path the branch has that
#      the mirror does not is a path the mirror is not supposed to have (otherwise: VIOLATION).
#   2. content: for every shared path, the blob hash is identical.
#
# Usage: tools/mirror-sync.sh [BRANCH_WORKTREE] [MIRROR_WORKTREE]
set -u

BRANCH=${1:?branch worktree path}
MIRROR=${2:?mirror worktree path}
ALLOW="$BRANCH/tools/mirror-allow.txt"
if [ ! -f "$ALLOW" ]; then
  echo "NO ALLOWLIST: $ALLOW is missing. Nothing is allowed without it, so nothing can be proved." >&2
  exit 1
fi

# Never published, even inside an allowed prefix.
DENY=(
  'tools/printer-sim/tolbaprint_sim/certs/printer-cert.pem'
  'tools/printer-sim/tolbaprint_sim/certs/printer-key.pem'
)
# Allowed to exist on the mirror side only: the mirror's own CI entry point.
MIRROR_ONLY=(
  '.github/workflows/ci-mirror.yml'
)

mirror_allowed() {
  local p=$1 e
  for e in "${DENY[@]}"; do [ "$p" = "$e" ] && return 1; done
  while IFS= read -r e; do
    case "$e" in ''|'#'*) continue;; esac
    case "$e" in
      */) case "$p" in "$e"*) return 0;; esac ;;
      *)  [ "$p" = "$e" ] && return 0 ;;
    esac
  done < "$ALLOW"
  return 1
}
allow_mirror_only() {
  local p=$1 e
  for e in "${MIRROR_ONLY[@]}"; do [ "$p" = "$e" ] && return 0; done
  return 1
}

fail=0

for wt in "$BRANCH" "$MIRROR"; do
  if [ -n "$(git -C "$wt" status --porcelain)" ]; then
    echo "UNCOMMITTED: $wt has changes; commit or revert before comparing" >&2
    fail=1
  fi
done
[ "$fail" = 0 ] || exit 1

# Paths may contain spaces and non-ASCII characters: emit "blob<TAB>path" with
# core.quotePath off so nothing is escaped into a name that will not match.
tree_dump() {
  git -C "$1" -c core.quotePath=false ls-tree -r HEAD -z \
    | tr '\0' '\n' \
    | awk -F'\t' 'NF==2 { split($1,a," "); print a[3]"\t"$2 }'
}

tree_dump "$BRANCH" | sort -t"$(printf '\t')" -k2 > /tmp/.ms_branch
tree_dump "$MIRROR" | sort -t"$(printf '\t')" -k2 > /tmp/.ms_mirror

cut -f2 /tmp/.ms_branch | sort > /tmp/.ms_branch_paths
cut -f2 /tmp/.ms_mirror | sort > /tmp/.ms_mirror_paths

echo "branch paths: $(wc -l < /tmp/.ms_branch_paths)"
echo "mirror paths: $(wc -l < /tmp/.ms_mirror_paths)"

# In the branch, absent from the mirror: fine only when the mirror is not supposed to publish it.
echo "--- in the branch, not in the mirror:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  if mirror_allowed "$p"; then
    echo "  VIOLATION $p"
    fail=1
  fi
done < <(comm -23 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths)

# In the mirror, absent from the branch: fine only for the mirror's own CI entry point. This is the
# check that catches a file the public repo carries and the branch does not - the direction that
# published the leaked material, since a leaked path the branch also had passed both older checks.
echo "--- in the mirror, not in the branch:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_mirror_only "$p" || { echo "  VIOLATION $p"; fail=1; }
done < <(comm -13 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths)

# A shared path that is not allowed is a leak whether or not the two sides agree on its content:
# the branch is private, the mirror is not, so "identical" is not "safe to publish".
echo "--- in the mirror and not allowed there:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_mirror_only "$p" && continue
  mirror_allowed "$p" || { echo "  VIOLATION $p"; fail=1; }
done < /tmp/.ms_mirror_paths

echo "--- same path, different content:"
diffs=$(awk -F'\t' 'NR==FNR { h[$2]=$1; next } ($2 in h) && h[$2]!=$1 { print "  VIOLATION "$2 }' /tmp/.ms_branch /tmp/.ms_mirror)
if [ -n "$diffs" ]; then echo "$diffs"; fail=1; fi

if [ "$fail" = 0 ]; then
  echo "SYNC OK: every published path is on the allowlist and every shared path matches."
else
  echo "SYNC FAILED: the mirror is not a clean copy of the branch. Do not push." >&2
fi
exit $fail
