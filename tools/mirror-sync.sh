#!/usr/bin/env bash
# Prove the mirror is a copy of the branch before pushing either.
#
# The test is SET equality plus content equality, not "shared paths match".
# An earlier version of this check only compared paths present in both trees,
# so six files that the branch had reverted survived in the mirror, CI ran on
# them, and a run that could not build anything reported as if it had tested
# the branch.
#
# Usage: tools/mirror-sync.sh [BRANCH_WORKTREE] [MIRROR_WORKTREE]
# Defaults: $PWD and ../tpsrc are not assumed - pass both explicitly.
set -u

BRANCH=${1:?branch worktree path}
MIRROR=${2:?mirror worktree path}

# Paths that are allowed to exist on only one side. Every entry is a decision,
# and anything not listed here fails the check.
BRANCH_ONLY=(
  'tools/printer-sim/tolbaprint_sim/certs/printer-cert.pem'   # public mirror must never carry a private key
  'tools/printer-sim/tolbaprint_sim/certs/printer-key.pem'
)
MIRROR_ONLY=(
  '.github/workflows/ci-mirror.yml'                            # the mirror's own CI entry point
)
# Prefixes that stay out of the public mirror: the rendered spec and the
# audit/report docs are not code and not tooling.
BRANCH_ONLY_PREFIXES=(
  '_rendered_spec/'
  'remote_nitg/'   # a foreign PHP project that is not TolbaPrint: not his code to publish
)

allow_branch_only() {
  local p=$1 e
  for e in "${BRANCH_ONLY[@]}"; do [ "$p" = "$e" ] && return 0; done
  for e in "${BRANCH_ONLY_PREFIXES[@]}"; do case "$p" in "$e"*) return 0;; esac; done
  # root-level documents (reports, specs, ledgers) are branch-only by design
  case "$p" in */*) return 1;; *.md|*.txt) return 0;; esac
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

echo "--- in the branch, not in the mirror:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_branch_only "$p" || { echo "  VIOLATION $p"; fail=1; }
done < <(comm -23 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths)

echo "--- in the mirror, not in the branch:"
while IFS= read -r p; do
  [ -n "$p" ] || continue
  allow_mirror_only "$p" || { echo "  VIOLATION $p"; fail=1; }
done < <(comm -13 /tmp/.ms_branch_paths /tmp/.ms_mirror_paths)

echo "--- same path, different content:"
diffs=$(awk -F'\t' 'NR==FNR { h[$2]=$1; next } ($2 in h) && h[$2]!=$1 { print "  VIOLATION "$2 }' /tmp/.ms_branch /tmp/.ms_mirror)
if [ -n "$diffs" ]; then echo "$diffs"; fail=1; fi

if [ "$fail" = 0 ]; then
  echo "SYNC OK: path sets equal (outside the listed exceptions) and every shared path matches."
else
  echo "SYNC FAILED: the mirror is not a copy of the branch. Do not push." >&2
fi
exit $fail
