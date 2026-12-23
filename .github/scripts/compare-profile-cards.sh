#!/usr/bin/env bash
# Compares the profile cards of a pull request with the snapshots on its base commit.
# Inputs (environment): BASE_SHA, HEAD_SHA, LABELS_JSON (JSON array of label names),
# APPROVAL_PREFIX and APPROVAL_SHA_LENGTH (the approval label is the prefix plus that many hex digits of HEAD_SHA).
set -euo pipefail

: "${APPROVAL_PREFIX:=visual-aprovado-}"
: "${APPROVAL_SHA_LENGTH:=12}"
: "${LABELS_JSON:=[]}"
mvnw="${MVNW:-./mvnw}"
profile_dir=src/test/resources/visual/profile
base_dir=target/visual-base
gate_dir=target/visual-gate

for sha in "${BASE_SHA:-}" "${HEAD_SHA:-}"; do
  if ! [[ "$sha" =~ ^[0-9a-f]{40}$ ]]; then
    echo "::error::BASE_SHA and HEAD_SHA must be full commit ids."
    exit 1
  fi
done
if ! [[ "$APPROVAL_SHA_LENGTH" =~ ^[0-9]+$ ]] || (( APPROVAL_SHA_LENGTH < 7 || APPROVAL_SHA_LENGTH > 40 )); then
  echo "::error::APPROVAL_SHA_LENGTH must be between 7 and 40."
  exit 1
fi

if ! git cat-file -e "$BASE_SHA^{commit}" 2>/dev/null; then
  git fetch --no-tags --depth=1 origin "$BASE_SHA"
fi
if ! git cat-file -e "$BASE_SHA:$profile_dir" 2>/dev/null; then
  echo "The base branch has no profile snapshots yet."
  exit 0
fi

approval_label="${APPROVAL_PREFIX}${HEAD_SHA:0:$APPROVAL_SHA_LENGTH}"
approved=false
if jq -e --arg label "${approval_label,,}" \
    'type == "array" and any(.[]; type == "string" and ascii_downcase == $label)' <<<"$LABELS_JSON" >/dev/null; then
  approved=true
fi

mkdir -p "$base_dir/$profile_dir" "$gate_dir/compared" "$gate_dir/diverged" target/visual-diff
rm -f target/visual-base/src/test/resources/visual/profile/* target/visual-gate/compared/* \
  target/visual-gate/diverged/* target/visual-gate/inventory target/visual-diff/*
git archive "$BASE_SHA" "$profile_dir" | tar -x -C "$base_dir"

status=0
"$mvnw" -B -q test -Dtest=ProfileVisualRegressionTest \
  -Dvisual.baseline="$PWD/$base_dir/$profile_dir" -Dvisual.approved="$approved" || status=$?

expected=$(grep -c '[^[:space:]]' "$profile_dir/urls.txt" || true)
compared=$(find "$gate_dir/compared" -type f | wc -l)
diverged=$(find "$gate_dir/diverged" -type f | wc -l)

if (( status != 0 )); then
  if [[ "$approved" == false ]] && (( diverged > 0 )); then
    echo "::error::This pull request changes $diverged card(s) shown on the profile. See the profile-visual-diff artifact; the owner approves commit ${HEAD_SHA:0:$APPROVAL_SHA_LENGTH} with the label $approval_label."
  else
    echo "::error::The profile comparison did not complete (exit $status). An approval label releases only card changes the comparator confirmed."
  fi
  exit 1
fi
if (( expected == 0 || compared != expected )) || [[ ! -f "$gate_dir/inventory" ]]; then
  echo "::error::The profile comparison compared $compared of $expected cards; the comparator must find and run every card."
  exit 1
fi
if (( diverged > 0 )); then
  echo "::notice::This pull request changes $diverged card(s) shown on the profile; commit ${HEAD_SHA:0:$APPROVAL_SHA_LENGTH} carries the label $approval_label."
else
  echo "The profile cards match the base branch."
fi
