#!/usr/bin/env bash
# Fails when the tag of the linter in qodana.yaml does not match the release of qodana-action that the workflow pins
# (ADR 002). It does not compare the checksum. It prints GitHub Actions error annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

action=$(sed -n 's|.*uses: *JetBrains/qodana-action@[0-9a-f]\{40\} *# *v\([0-9][^[:space:]]*\).*|\1|p' .github/workflows/run-qodana.yml | sort -u)
linter=$(sed -n 's|^linter: *jetbrains/qodana-jvm-community:\([^@]*\).*|\1|p' qodana.yaml)
[ -n "$action" ] && [ -n "$linter" ] || fail "could not read the release of qodana-action or the linter of qodana.yaml"
[ "$linter" = "$(printf '%s' "$action" | cut -d. -f1,2)" ] || fail "qodana.yaml pins the linter $linter, qodana-action is $action: update the tag and the checksum"
echo "The tag $linter of the Qodana linter matches qodana-action $action."
