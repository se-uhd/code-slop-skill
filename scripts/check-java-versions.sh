#!/usr/bin/env bash
# Fails when gradle/libs.versions.toml (`java`, the source of truth), mise.toml, and
# gradle/gradle-daemon-jvm.properties name different Java major versions (ADR 002). It prints GitHub Actions error
# annotations.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() {
    echo "::error::$*" >&2
    exit 1
}

catalog=$(sed -n 's/^java = "\([0-9][0-9]*\)".*/\1/p' gradle/libs.versions.toml)
mise=$(sed -n "s/^java *= *.*-\([0-9][0-9]*\).*/\1/p" mise.toml)
daemon=$(sed -n 's/^toolchainVersion=\([0-9][0-9]*\)$/\1/p' gradle/gradle-daemon-jvm.properties)
[ -n "$catalog" ] && [ -n "$mise" ] && [ -n "$daemon" ] || fail "could not read the Java major of the version catalog, mise.toml, or the daemon"
[ "$catalog" = "$mise" ] || fail "mise.toml pins Java $mise, the version catalog $catalog"
[ "$catalog" = "$daemon" ] || fail "gradle/gradle-daemon-jvm.properties pins Java $daemon, the version catalog $catalog. Update the file with the Gradle task updateDaemonJvm --jvm-version=$catalog"
echo "Java $catalog in the version catalog, mise.toml, and the Gradle daemon."
