#!/usr/bin/env bash
# Fails when the copies of a pinned version disagree or a toolchain or build input is not pinned (ADR 002):
#
#  1. gradle/libs.versions.toml (`java`, the source of truth), mise.toml, and gradle/gradle-daemon-jvm.properties
#     name the same Java major version.
#  2. detekt runs on the Kotlin compiler that it was built with: `detekt-kotlin` in the catalog equals the compiler in
#     the Gradle module metadata of detekt-core. If the metadata cannot be fetched in 4 attempts, the check is skipped
#     locally and fails in CI.
#  3. The linter in qodana.yaml matches the release of qodana-action that the workflow pins.
#  4. Every action in a workflow is pinned to a full commit SHA, with its release in a trailing `# vX.Y.Z` comment,
#     except a reusable workflow of this repository. The SHA is the commit of that tag in the repository of the action.
#     If GitHub cannot be reached in 4 attempts, the comparison is skipped locally and fails in CI.
#  5. Gradle verifies the signatures and checksums of the dependencies, strictly in CI and leniently locally. A script
#     that a workflow runs passes gradleArgs to each Gradle call and adds strict verification to gradleArgs in CI.
#  6. mise.toml pins each tool to an exact version, not to a prefix such as `9.9`, and the wrapper properties name the
#     Gradle version of mise.toml for IntelliJ and Qodana. A code-slop release counts as exact with a name such as
#     `2026-12_rev3`.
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

# Runs the command up to 4 times, with pauses of 5, 10, and 20 seconds. Maven Central and GitHub sometimes reject
# requests from a CI run for a short time, for example with status 429.
with_retries() {
    local pause=5 attempt
    for attempt in 1 2 3 4; do
        "$@" && return 0
        [ "$attempt" -eq 4 ] || sleep "$pause"
        pause=$((pause * 2))
    done
    return 1
}

### 1. Java ###
catalog=$(sed -n 's/^java = "\([0-9][0-9]*\)".*/\1/p' gradle/libs.versions.toml)
mise=$(sed -n "s/^java *= *.*-\([0-9][0-9]*\).*/\1/p" mise.toml)
daemon=$(sed -n 's/^toolchainVersion=\([0-9][0-9]*\)$/\1/p' gradle/gradle-daemon-jvm.properties)
[ -n "$catalog" ] && [ -n "$mise" ] && [ -n "$daemon" ] || fail "could not read the Java major of the catalog, mise.toml, or the daemon"
[ "$catalog" = "$mise" ] || fail "mise.toml pins Java $mise, the version catalog $catalog"
[ "$catalog" = "$daemon" ] || fail "gradle/gradle-daemon-jvm.properties pins Java $daemon, so update it with the Gradle task updateDaemonJvm --jvm-version=$catalog"
echo "Java $catalog in the catalog, mise.toml, and the Gradle daemon."

### 2. detekt and its Kotlin ###
detekt=$(sed -n 's/^detekt = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
detekt_kotlin=$(sed -n 's/^detekt-kotlin = "\([^"]*\)".*/\1/p' gradle/libs.versions.toml)
module=$(with_retries curl -fsSL --max-time 20 "https://repo1.maven.org/maven2/dev/detekt/detekt-core/$detekt/detekt-core-$detekt.module" 2>/dev/null || true)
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
# GitHub also resolves a commit of a fork under the name of the repository, so a SHA counts only when the release tag
# points to it. For an annotated tag, the line for `<tag>^{}` holds the commit.
pins=$(grep -Eh '^[[:space:]]*(- )?uses:' .github/workflows/*.yml |
    sed -n 's|.*uses: *\([^@[:space:]]*\)@\([0-9a-f]\{40\}\) # \(v[0-9][0-9.]*\)$|\1 \2 \3|p' | sort -u)
checked=0
while read -r action sha version; do
    [ -n "$action" ] || continue
    repository=$(printf '%s' "$action" | cut -d/ -f1,2)
    if ! tags=$(with_retries git ls-remote --tags "https://github.com/$repository" "refs/tags/$version" "refs/tags/$version^{}" 2>/dev/null); then
        unreachable "the tags of $repository"
        continue
    fi
    commit=$(printf '%s\n' "$tags" | awk '$2 ~ /\^\{\}$/ { peeled = $1 } { plain = $1 } END { print (peeled != "" ? peeled : plain) }')
    [ -n "$commit" ] || fail "$repository has no tag $version, which the pin $action@$sha names"
    [ "$commit" = "$sha" ] || fail "$action@$sha is not the commit of $version, which is $commit"
    checked=$((checked + 1))
done <<< "$pins"
echo "Every action is pinned to a commit, and $checked pins match the tags of their releases."

### 5. Dependency verification ###
grep -q '<verify-signatures>true</verify-signatures>' gradle/verification-metadata.xml 2>/dev/null ||
    fail "gradle/verification-metadata.xml is missing or does not verify signatures"
lenientCalls=$(grep -En '(^|[[:space:]])gradle[[:space:]]' .github/workflows/*.yml | grep -Ev '^[^:]+:[0-9]+:[[:space:]]*#' |
    grep -v -- '--dependency-verification strict' || true)
[ -z "$lenientCalls" ] || fail "Gradle calls without --dependency-verification strict: $(printf '%s' "$lenientCalls" | tr '\n' ' ')"
# The scripts that a workflow runs, such as scripts/pit-job.sh, pass gradleArgs to Gradle.
strict="[ -z \"\${CI:-}\" ] || gradleArgs+=(--dependency-verification strict)"
while read -r script; do
    calls=$(grep -En '(^|[[:space:];&|(!])gradle[[:space:]]' "$script" | grep -Ev '^[0-9]+:[[:space:]]*#' || true)
    [ -n "$calls" ] || continue
    grep -Fqx "$strict" "$script" ||
        fail "$script calls Gradle and does not add --dependency-verification strict to gradleArgs in CI"
    callsWithoutArgs=$(printf '%s\n' "$calls" | grep -Fv 'gradleArgs[@]' | grep -v -- '--dependency-verification strict' || true)
    [ -z "$callsWithoutArgs" ] || fail "Gradle calls of $script without gradleArgs: $(printf '%s' "$callsWithoutArgs" | tr '\n' ' ')"
done < <(grep -Eho 'scripts/[A-Za-z0-9_.-]+\.sh' .github/workflows/*.yml | sort -u)
[ "$(sed -n 's/^org\.gradle\.dependency\.verification=\(.*\)$/\1/p' gradle.properties)" = lenient ] ||
    fail "gradle.properties must set org.gradle.dependency.verification=lenient"
echo "Gradle verifies the dependencies, strictly in CI, also in the scripts of the workflows."
pinned=$(sed -n '/<trusted-keys>/,/<\/trusted-keys>/p' gradle/verification-metadata.xml | grep -E '<(trusted-key|trusting)[[:space:]][^>]*version=' || true)
[ -z "$pinned" ] || fail "trusted keys in gradle/verification-metadata.xml name a version: $(printf '%s' "$pinned" | head -3 | tr '\n' ' ')"
echo "No trusted key is pinned to a version."

### 6. Exact versions of the tools ###
# With a prefix such as '9.9' or 'temurin-25', mise takes the newest matching version, so a machine with an older
# patch release builds with other tools than CI.
prefixPins=$(sed -n '/^\[tools\]/,/^\[/p' mise.toml | grep -Ev '^[[:space:]]*(#|\[|$)' |
    sed -n "s/^\([^=]*\)= *{\{0,1\} *\(version *= *\)\{0,1\}[\"']\([^\"']*\)[\"'].*/\1 \3/p" |
    awk '{ version = $NF; sub(/^[a-z]+-/, "", version)
        if (version !~ /^[0-9]+[.][0-9]+[.][0-9]+/ && version !~ /^[0-9][0-9][0-9][0-9]-[0-9][0-9](_rev[0-9]+)?$/) print }')
[ -z "$prefixPins" ] || fail "mise.toml pins a prefix instead of an exact version: $(printf '%s' "$prefixPins" | tr '\n' ' ')"
gradle=$(sed -n "s/^gradle *= *[\"']\([^\"']*\)[\"'].*/\1/p" mise.toml)
[ -f gradle/wrapper/gradle-wrapper.properties ] || fail "gradle/wrapper/gradle-wrapper.properties is missing"
wrapper=$(sed -n 's|^distributionUrl=.*/gradle-\([0-9][0-9.]*\)-bin\.zip$|\1|p' gradle/wrapper/gradle-wrapper.properties)
[ -n "$gradle" ] && [ "$gradle" = "$wrapper" ] ||
    fail "mise.toml pins Gradle ${gradle:-none}, gradle/wrapper/gradle-wrapper.properties ${wrapper:-none}"
grep -Eq '^distributionSha256Sum=[0-9a-f]{64}$' gradle/wrapper/gradle-wrapper.properties ||
    fail "gradle/wrapper/gradle-wrapper.properties has no distributionSha256Sum"
echo "mise.toml pins the exact version of each tool, and the wrapper properties name Gradle $gradle."
