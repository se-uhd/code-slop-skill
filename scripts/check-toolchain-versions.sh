#!/usr/bin/env bash
# Fails when the copies of a pinned version disagree or a toolchain or build input is not pinned (ADR 002):
#
#  1. The Java major of gradle/libs.versions.toml (`java`, the source of truth), mise.toml, and
#     gradle/gradle-daemon-jvm.properties agree.
#  2. detekt runs on the Kotlin compiler that it was built with: `detekt-kotlin` of the catalog equals the compiler of
#     the Gradle module metadata of detekt-core. A run that cannot fetch the metadata skips the check locally and
#     fails under CI.
#  3. The linter of qodana.yaml belongs to the release of qodana-action that the workflow pins.
#  4. Every workflow action is pinned to a full commit SHA with its release in a trailing `# vX.Y.Z` comment, except a
#     reusable workflow of the repository itself.
#  5. Gradle verifies the signatures and checksums of the dependencies, strictly in CI and leniently locally.
#
# It prints GitHub Actions error annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

unreachable() {
    [ -z "${CI:-}" ] || fail "could not fetch $1, so the check did not run"
    echo "::warning::could not fetch $1, so the check did not run"
}

### 1. Java ###
catalog=$(sed -n 's/^java = "\([0-9][0-9]*\)".*/\1/p' gradle/libs.versions.toml)
mise=$(sed -n "s/^java *= *.*-\([0-9][0-9]*\).*/\1/p" mise.toml)
daemon=$(sed -n 's/^toolchainVersion=\([0-9][0-9]*\)$/\1/p' gradle/gradle-daemon-jvm.properties)
[ -n "$catalog" ] && [ -n "$mise" ] && [ -n "$daemon" ] || fail "could not read the Java major of the catalog, mise.toml, or the daemon"
[ "$catalog" = "$mise" ] || fail "mise.toml pins Java $mise, the version catalog $catalog"
[ "$catalog" = "$daemon" ] || fail "gradle/gradle-daemon-jvm.properties pins Java $daemon, so run gradle updateDaemonJvm --jvm-version=$catalog"
echo "Java $catalog in the catalog, mise.toml, and the Gradle daemon."

### 2. detekt and its Kotlin ###
detekt=$(sed -n 's/^detekt = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
detekt_kotlin=$(sed -n 's/^detekt-kotlin = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
module=$(curl -fsSL --max-time 20 "https://repo1.maven.org/maven2/dev/detekt/detekt-core/$detekt/detekt-core-$detekt.module" 2>/dev/null || true)
if [ -z "$module" ]; then
    unreachable "the module metadata of detekt $detekt"
else
    built=$(printf '%s' "$module" | jq -r '[.variants[]?.dependencies[]? | select(.group == "org.jetbrains.kotlin" and .module == "kotlin-compiler") | .version.requires] | first // "none"')
    [ "$built" = "$detekt_kotlin" ] || fail "detekt $detekt was built with Kotlin $built, but detekt-kotlin is $detekt_kotlin"
    echo "detekt $detekt runs on Kotlin $detekt_kotlin."
fi

### 3. Qodana ###
action=$(sed -n 's|.*uses: *JetBrains/qodana-action@[0-9a-f]\{40\} *# *v\([0-9][^[:space:]]*\).*|\1|p' .github/workflows/qodana.yml | sort -u)
linter=$(sed -n 's|^linter: *jetbrains/qodana-jvm-community:\(.*\)$|\1|p' qodana.yaml)
[ -n "$action" ] && [ -n "$linter" ] || fail "could not read the release of qodana-action or the linter of qodana.yaml"
[ "$linter" = "$(printf '%s' "$action" | cut -d. -f1,2)" ] || fail "qodana.yaml pins the linter $linter, qodana-action is $action"
echo "The Qodana linter $linter matches qodana-action $action."

### 4. Actions ###
# A reusable workflow of this repository (uses: ./.github/workflows/...) comes from the same commit and needs no pin.
unpinned=$(grep -En '^[[:space:]]*(- )?uses:' .github/workflows/*.yml | grep -Ev 'uses: *[^@[:space:]]+@[0-9a-f]{40} # v[0-9][0-9.]*$' |
    grep -Ev 'uses: *\./\.github/workflows/' || true)
[ -z "$unpinned" ] || fail "actions not pinned as '@<full commit SHA> # vX.Y.Z': $(printf '%s' "$unpinned" | tr '\n' ' ')"
echo "Every action is pinned to a commit."

### 5. Dependency verification ###
grep -q '<verify-signatures>true</verify-signatures>' gradle/verification-metadata.xml 2>/dev/null ||
    fail "gradle/verification-metadata.xml is missing or does not verify signatures"
lax=$(grep -En '(^|[[:space:]])gradle[[:space:]]' .github/workflows/*.yml | grep -Ev '^[^:]+:[0-9]+:[[:space:]]*#' |
    grep -v -- '--dependency-verification strict' || true)
[ -z "$lax" ] || fail "Gradle calls without --dependency-verification strict: $(printf '%s' "$lax" | tr '\n' ' ')"
[ "$(sed -n 's/^org\.gradle\.dependency\.verification=\(.*\)$/\1/p' gradle.properties)" = lenient ] ||
    fail "gradle.properties must set org.gradle.dependency.verification=lenient"
echo "Gradle verifies the dependencies, strictly in CI."
pinned=$(sed -n '/<trusted-keys>/,/<\/trusted-keys>/p' gradle/verification-metadata.xml | grep -E '<(trusted-key|trusting)[[:space:]][^>]*version=' || true)
[ -z "$pinned" ] || fail "trusted keys in gradle/verification-metadata.xml name a version: $(printf '%s' "$pinned" | head -3 | tr '\n' ' ')"
echo "No trusted key is pinned to a version."
