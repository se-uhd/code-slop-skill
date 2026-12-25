#!/usr/bin/env bash
# Fails when detekt does not run on the Kotlin compiler that it was built with (ADR 002): `detekt-kotlin` in
# gradle/libs.versions.toml must equal the version of the Kotlin Analysis API in the Gradle module metadata of
# detekt-core. If the metadata cannot be fetched in 4 attempts, the check is skipped locally and fails in CI. It prints
# GitHub Actions error annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

unreachable() {
    [ -z "${CI:-}" ] || fail "the check did not run, because the script could not fetch $1"
    echo "::warning::the check did not run, because the script could not fetch $1"
}

# Maven Central answered a job of the release 2026-11 with status 429, so curl retries a request 3 times, 4 attempts in
# all. curl waits for the time in the header Retry-After of the answer, or 1 s and then twice as long each time (curl
# --retry).
retries=3

detekt=$(sed -n 's/^detekt = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
detekt_kotlin=$(sed -n 's/^detekt-kotlin = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
# curl writes to a file, because a retry after a partial transfer can repeat data on stdout (curl --retry).
metadata=$(mktemp)
trap 'rm -f "$metadata"' EXIT
module=""
if curl -fsSL --retry "$retries" --output "$metadata" "https://repo1.maven.org/maven2/dev/detekt/detekt-core/$detekt/detekt-core-$detekt.module" 2>/dev/null; then
    module=$(cat "$metadata")
fi
if [ -z "$module" ]; then
    unreachable "the module metadata of detekt $detekt"
else
    built=$(printf '%s' "$module" | jq -r '[.variants[]?.dependencies[]? | select(.group == "org.jetbrains.kotlin" and .module == "kotlin-analysis-api-implementation") | .version.requires] | first // "none"')
    [ "$built" = "$detekt_kotlin" ] || fail "detekt $detekt was built with Kotlin $built, but detekt-kotlin is $detekt_kotlin"
    echo "detekt $detekt runs on Kotlin $detekt_kotlin."
fi
