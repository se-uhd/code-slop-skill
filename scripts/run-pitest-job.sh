#!/usr/bin/env bash
# Runs PIT over every class of one job the way the weekly run of .github/workflows/run-pitest.yml does (ADR 007, ADR
# 012):
#
#   scripts/run-pitest-job.sh "<tasks>" ["<packages>"] ["<excluded packages>"]
#
# <tasks> are the PIT tasks of the job, such as ":cli:pitest" or ":detekt:pitest". The cli packages that
# the job includes or excludes are names such as "checks" or "catalog hook". PITEST_GRADLE_ARGS holds extra arguments
# for Gradle. When CI is set, Gradle verifies the dependencies strictly (ADR 002).
#
# PITEST_DEPENDENCIES names the archive of the Gradle dependency cache that scripts/download-pitest-dependencies.sh
# writes. With it, Gradle reads that archive as its read-only dependency cache and runs offline, so that the job sends
# no requests to Maven Central (ADR 007).
#
# When a minion dies, PIT counts its mutant as detected. If a run passes but PIT lost a minion, the script runs it once
# more and fails if PIT loses a minion again. Each run passes --rerun after each PIT task, because the script finds a
# lost minion in the log of the run. Without --rerun, Gradle skips the task in the second run as up to date, or takes
# the result of an earlier run from the build cache, and the log does not show a lost minion.
set -euo pipefail
# Arrays expand as ${name[@]+"${name[@]}"}, because the bash 3.2 of macOS treats an empty array as unset.

tasks=$1 packages=${2:-} excluded=${3:-}
read -r -a gradleArgs <<< "${PITEST_GRADLE_ARGS:-}"
[ -z "${CI:-}" ] || gradleArgs+=(--dependency-verification strict)

# The archive from scripts/download-pitest-dependencies.sh, which Gradle reads as its read-only dependency cache
if [ -n "${PITEST_DEPENDENCIES:-}" ]; then
    readOnlyCache=$(mktemp -d)
    tar -C "$readOnlyCache" -xf "$PITEST_DEPENDENCIES"
    export GRADLE_RO_DEP_CACHE=$readOnlyCache
    gradleArgs+=(--offline)
fi
read -r -a taskList <<< "$tasks"

globs() {
    [ -n "$1" ] || return 0
    local names
    read -r -a names <<< "$1"
    printf 'de.seuhd.codeslop.cli.%s.*\n' "${names[@]}" | paste -sd , -
}
includedGlobs=$(globs "$packages")
excludedGlobs=$(globs "$excluded")

# The properties that limit PIT to the classes of the job.
jobProperties=()
[ -z "$includedGlobs" ] || jobProperties+=("-PpitestTargets=$includedGlobs")
[ -z "$excludedGlobs" ] || jobProperties+=("-PpitestExcluded=$excludedGlobs")

runPitest() {
    local log attempt arg runArgs=()
    for arg in "$@"; do
        runArgs+=("$arg")
        case $arg in *:pitest) runArgs+=(--rerun) ;; esac
    done
    log=$(mktemp)
    for attempt in 1 2; do
        if ! gradle "${runArgs[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"} 2>&1 | tee "$log"; then
            rm -f "$log"
            return 1
        fi
        if ! grep -q 'Minion did not start or died' "$log"; then
            rm -f "$log"
            return 0
        fi
        echo "PIT lost a minion in run $attempt and counted its mutant as detected."
    done
    rm -f "$log"
    echo "run-pitest-job.sh: the mutation score is not reliable, because PIT lost a minion in both runs" >&2
    return 1
}

runPitest "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"}
