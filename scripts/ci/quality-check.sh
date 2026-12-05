#!/usr/bin/env bash
# Static quality checks for a change. Run from the repo checkout.
# The "Native SDK update (agent)" workflow runs them as a gate after the agents, and the
# native-sdk-update skill runs them before committing.
#
#   bash scripts/ci/quality-check.sh [BASE_REF]   # default: $NATIVE_SDK_BASE_REF, else origin/develop
#
# - Prettier: the TypeScript files of the plugin and the demo changed since BASE_REF, committed
#   or not, that are new or were formatted on the base. A few older files (the demo's main page)
#   aren't formatted, and reformatting them in an update would bury its real changes, so they
#   are listed and skipped.
# - TypeScript of the plugin (packages/ia-sdk) and of the demo app (apps/demo): any error fails.
set -o pipefail
cd "$(git rev-parse --show-toplevel)" || exit 1
BASE_REF="${1:-${NATIVE_SDK_BASE_REF:-origin/develop}}"
base="$(git merge-base HEAD "$BASE_REF")" || { echo "::error::No merge base with $BASE_REF"; exit 1; }
fail=0
step() { printf '\n==> %s\n' "$*"; }

step "npm install"
[ -d node_modules ] || npm install >/dev/null 2>&1 || { echo "::error::npm install failed"; exit 1; }

step "Prettier (files changed since $BASE_REF)"
prettier=node_modules/.bin/prettier
formatted_on_base() { git show "$base:$1" | "$prettier" --stdin-filepath "$1" 2>/dev/null | cmp -s - <(git show "$base:$1"); }
changed=() skipped=()
while IFS= read -r f; do
  [ -f "$f" ] || continue
  case "$f" in *.d.ts) continue ;; esac
  if git cat-file -e "$base:$f" 2>/dev/null && ! formatted_on_base "$f"; then skipped+=("$f"); else changed+=("$f"); fi
done < <( { git diff --name-only --diff-filter=AMR "$base" -- 'packages/ia-sdk/*.ts' 'apps/demo/*.ts';
  git ls-files --others --exclude-standard -- 'packages/ia-sdk/*.ts' 'apps/demo/*.ts'; } | sort -u)
[ "${#skipped[@]}" -eq 0 ] || printf 'Skipped, not formatted on the base: %s\n' "${skipped[@]}"
if [ "${#changed[@]}" -eq 0 ]; then
  echo "No changed files to check."
elif ! "$prettier" --check "${changed[@]}"; then
  echo "::error::Run prettier --write on the files listed above"
  fail=1
fi

step "TypeScript (plugin and demo app)"
for project in packages/ia-sdk/tsconfig.json apps/demo/tsconfig.json; do
  out="$(npx tsc --noEmit -p "$project" 2>&1)"
  if grep -q 'error TS' <<<"$out"; then
    grep 'error TS' <<<"$out"
    echo "::error::TypeScript errors in ${project%/tsconfig.json}"
    fail=1
  else
    echo "${project%/tsconfig.json}: ok"
  fi
done

echo
[ "$fail" -eq 0 ] && echo "Quality check passed." || echo "Quality check failed."
exit "$fail"
