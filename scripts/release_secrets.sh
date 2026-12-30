#!/usr/bin/env bash
# Gives GitHub what .github/workflows/release.yml signs a release with. Run it at home, once, and again if a key changes.
# From local.properties: RELEASE_SIGNING (the file with the passwords; the keystore is beside it), MAPS_API_KEY and PKE_MASTER_KEY.
# GitHub stores them encrypted, shows them to nobody, and gives them only to a tag like v1.0.1.
set -euo pipefail
cd "$(dirname "$0")/.."
from=${1:-local.properties}
value() { sed -n "s/^$1=//p" "$from" | head -1; }
props=$(value RELEASE_SIGNING); maps=$(value MAPS_API_KEY); pke=$(value PKE_MASTER_KEY)
[ -f "$props" ] && [ -f "$(dirname "$props")/release.keystore" ] && [ -n "$maps" ] && [ -n "$pke" ] || { echo "RELEASE_SIGNING, MAPS_API_KEY or PKE_MASTER_KEY is missing in $from"; exit 1; }
repo=$(gh repo view --json nameWithOwner -q .nameWithOwner)
printf '%s' '{"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}' | gh api -X PUT "repos/$repo/environments/release" --input - >/dev/null
gh api "repos/$repo/environments/release/deployment-branch-policies" -q '.branch_policies[].name' | grep -qx 'v\*' ||
  gh api -X POST "repos/$repo/environments/release/deployment-branch-policies" -f name='v*' -f type=tag >/dev/null
base64 < "$(dirname "$props")/release.keystore" | gh secret set RELEASE_KEYSTORE_B64 --env release -R "$repo"
gh secret set RELEASE_SIGNING_PROPERTIES --env release -R "$repo" < "$props"
printf '%s' "$maps" | gh secret set MAPS_API_KEY --env release -R "$repo"
printf '%s' "$pke" | gh secret set PKE_MASTER_KEY --env release -R "$repo"
echo "Done. These are set, for version tags only:"; gh secret list --env release -R "$repo"
