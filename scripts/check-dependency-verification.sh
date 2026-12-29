#!/usr/bin/env bash
# Fails when Gradle does not verify the signatures and checksums of the dependencies strictly (ADR 002).
# gradle.properties may set no other mode than strict, the default of Gradle. A script that a workflow runs must pass
# gradleArgs to each Gradle call and add strict verification to gradleArgs in CI, and no trusted key may name a version.
# It prints GitHub Actions error annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

grep -q '<verify-signatures>true</verify-signatures>' gradle/verification-metadata.xml 2>/dev/null ||
    fail "gradle/verification-metadata.xml is missing or does not verify signatures"
lenientCalls=$(grep -En '(^|[[:space:]])gradle[[:space:]]' .github/workflows/*.yml | grep -Ev '^[^:]+:[0-9]+:[[:space:]]*#' |
    grep -v -- '--dependency-verification strict' || true)
[ -z "$lenientCalls" ] || fail "Gradle calls without --dependency-verification strict: $(printf '%s' "$lenientCalls" | tr '\n' ' ')"
# The scripts that a workflow runs, such as scripts/run-pitest-job.sh, pass gradleArgs to Gradle.
strict="[ -z \"\${CI:-}\" ] || gradleArgs+=(--dependency-verification strict)"
while read -r script; do
    calls=$(grep -En '(^|[[:space:];&|(!])gradle[[:space:]]' "$script" | grep -Ev '^[0-9]+:[[:space:]]*#' || true)
    [ -n "$calls" ] || continue
    grep -Fqx "$strict" "$script" ||
        fail "$script calls Gradle and does not add --dependency-verification strict to gradleArgs in CI"
    callsWithoutArgs=$(printf '%s\n' "$calls" | grep -Fv 'gradleArgs[@]' | grep -v -- '--dependency-verification strict' || true)
    [ -z "$callsWithoutArgs" ] || fail "Gradle calls of $script without gradleArgs: $(printf '%s' "$callsWithoutArgs" | tr '\n' ' ')"
done < <(grep -Eho 'scripts/[A-Za-z0-9_.-]+\.sh' .github/workflows/*.yml | sort -u)
mode=$(sed -n 's/^[[:space:]]*org\.gradle\.dependency\.verification[[:space:]]*[=:][[:space:]]*//p' gradle.properties)
[ "${mode:-strict}" = strict ] || fail "gradle.properties sets org.gradle.dependency.verification to $mode, not to strict"
echo "Gradle verifies the dependencies strictly, also in the scripts of the workflows."
pinned=$(sed -n '/<trusted-keys>/,/<\/trusted-keys>/p' gradle/verification-metadata.xml | grep -E '<(trusted-key|trusting)[[:space:]][^>]*version=' || true)
[ -z "$pinned" ] || fail "trusted keys in gradle/verification-metadata.xml name a version: $(printf '%s' "$pinned" | head -3 | tr '\n' ' ')"
echo "No trusted key is pinned to a version."
