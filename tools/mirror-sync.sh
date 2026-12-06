#!/usr/bin/env bash
# Prove the mirror is a clean copy of the branch before pushing either.
#
# The rule is a WHITELIST, not a list of exclusions, and it lives in one place: tools/mirror-allow.txt,
# read through tools/mirror-publishable.py. The mirror is PUBLIC, so it publishes app source and
# tooling and nothing else. The exclusion list this replaced named a few prefixes and root .md/.txt,
# and two .docx specifications, a foreign PHP project and a pass bundle went public because nobody
# had thought of those kinds. A whitelist cannot be surprised by a kind it has never seen.
#
# Four checks, and they answer different questions:
#   1. every path the mirror holds is allowed there (the leak check);
#   2. every allowed path the branch has, the mirror also has (the completeness check);
#   3. every path the mirror has that the branch does not is the mirror's own CI entry point;
#   4. every shared path has the same blob hash (the copy check).
# Check 1 is the one the old gate could not make: "identical on both sides" is not "safe to publish",
# because the branch is private and the mirror is not.
#
# Usage: tools/mirror-sync.sh [BRANCH_WORKTREE] [MIRROR_WORKTREE]
set -u

BRANCH=${1:?branch worktree path}
MIRROR=${2:?mirror worktree path}
ALLOW="$BRANCH/tools/mirror-allow.txt"
HELPER="$BRANCH/tools/mirror-publishable.py"
if [ ! -f "$ALLOW" ]; then
  echo "NO ALLOWLIST: $ALLOW is missing. Nothing is allowed without it, so nothing can be proved." >&2
  exit 1
fi
if [ ! -f "$HELPER" ]; then
  echo "NO RULE ENGINE: $HELPER is missing. The gate and the copy step must share one rule." >&2
  exit 1
fi

# Allowed to exist on the mirror side only: the mirror's own CI entry point.
MIRROR_ONLY=( '.github/workflows/ci-mirror.yml' )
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

# Paths may contain spaces and non-ASCII characters: emit "blob<TAB>path" with core.quotePath off so
# nothing is escaped into a name that will not match.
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

echo "--- in the mirror and not allowed there:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_mirror_only "$p" && continue
  echo "  VIOLATION $p"
  fail=1
done < <(python3 "$HELPER" "$ALLOW" --refused < /tmp/.ms_mirror_paths)

echo "--- allowed, in the branch, missing from the mirror:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  echo "  VIOLATION $p"
  fail=1
done < <(comm -23 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths | python3 "$HELPER" "$ALLOW")

echo "--- in the mirror, not in the branch:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_mirror_only "$p" || { echo "  VIOLATION $p"; fail=1; }
done < <(comm -13 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths)

echo "--- same path, different content:"
diffs=$(awk -F'\t' 'NR==FNR { h[$2]=$1; next } ($2 in h) && h[$2]!=$1 { print "  VIOLATION "$2 }' /tmp/.ms_branch /tmp/.ms_mirror)
if [ -n "$diffs" ]; then echo "$diffs"; fail=1; fi

if [ "$fail" = 0 ]; then
  echo "SYNC OK: every published path is on the allowlist, the mirror is complete, and every shared path matches."
else
  echo "SYNC FAILED: the mirror is not a clean copy of the branch. Do not push." >&2
fi
exit $fail
