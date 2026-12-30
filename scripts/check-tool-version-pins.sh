#!/usr/bin/env bash
# Fails when a mise file pins a tool to a prefix such as `9.9` instead of an exact version, or when
# gradle/wrapper/gradle-wrapper.properties does not name the Gradle version of mise.toml for IntelliJ and Qodana
# (ADR 002). A code-slop release counts as exact with a name such as `2026-12_rev3`. It prints GitHub Actions error
# annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

# With a prefix such as '9.9' or 'temurin-25', mise takes the newest matching version, so a machine with an older
# patch release builds with other tools than CI. The tables [tools."<tool>"] of a tool with a URL per platform belong
# to [tools], and their `version` line is checked like the other version pins.
prefixPins=$(sed -n '/^\[tools[]."]/,/^\[[^t]/p' mise.toml .config/code-slop/mise.toml | grep -Ev '^[[:space:]]*(#|\[|$)' |
    sed -n "s/^\([^=]*\)= *{\{0,1\} *\(version *= *\)\{0,1\}[\"']\([^\"']*\)[\"'].*/\1 \3/p" |
    awk '{ version = $NF; sub(/^[a-z]+-/, "", version)
        if (version !~ /^[0-9]+[.][0-9]+[.][0-9]+/ && version !~ /^[0-9][0-9][0-9][0-9]-[0-9][0-9](_rev[0-9]+)?$/) print }')
[ -z "$prefixPins" ] || fail "A mise file pins a prefix instead of an exact version: $(printf '%s' "$prefixPins" | tr '\n' ' ')"
gradle=$(sed -n "s/^gradle *= *[\"']\([^\"']*\)[\"'].*/\1/p" mise.toml)
[ -f gradle/wrapper/gradle-wrapper.properties ] || fail "gradle/wrapper/gradle-wrapper.properties is missing"
wrapper=$(sed -n 's|^distributionUrl=.*/gradle-\([0-9][0-9.]*\)-bin\.zip$|\1|p' gradle/wrapper/gradle-wrapper.properties)
[ -n "$gradle" ] && [ "$gradle" = "$wrapper" ] ||
    fail "mise.toml pins Gradle ${gradle:-none}, gradle/wrapper/gradle-wrapper.properties ${wrapper:-none}"
grep -Eq '^distributionSha256Sum=[0-9a-f]{64}$' gradle/wrapper/gradle-wrapper.properties ||
    fail "gradle/wrapper/gradle-wrapper.properties has no distributionSha256Sum"
echo "The mise files pin the exact version of each tool, and the wrapper properties name Gradle $gradle."
