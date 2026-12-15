#!/usr/bin/env bash
# Runs one PIT job the way the weekly run of .github/workflows/pitest.yml does (ADR 011, ADR 021):
#
#   scripts/pit-job.sh full "<tasks>" ["<packages>"] ["<excluded packages>"]
#   scripts/pit-job.sh merge "<tasks>" <shards>
#   scripts/pit-job.sh dependencies <archive>
#
# <tasks> are the PIT tasks of the job, such as ":cli:pitest" or ":detekt:pitest :models:pitest". The cli packages that
# the job includes or excludes are names such as "checks" or "catalog hook". PIT_GRADLE_ARGS holds extra arguments for
# Gradle. When CI is set, Gradle verifies the dependencies strictly (ADR 002). PIT_SHARD, such as 2/3, runs one shard
# of the job, that is, the classes that `code-slop mutation --list-shard` assigns to it by the costs in the report of
# the last full run in build/pit-reports/ (ADR 011). PIT_REPORT_KEY names that report and is the same for all shards of
# a job.
#
# - full runs PIT over every class of the job, or of its shard. It then stores the report of each subproject, the
#   classes of the shard, and PIT_REPORT_KEY in build/pit-reports/.
# - merge combines the reports that the <shards> shards of a full run store in build/pit-parts/<shard>/ into the report
#   of the job in build/pit-reports/. CI keeps this report for the costs of the shards in the next run. A single report
#   can also be in build/pit-parts/ itself, because actions/download-artifact puts the files there when the pattern
#   matches only one artifact. The mode fails unless all shards split by the same report and no class ran in two shards.
# - dependencies downloads the dependencies that the Gradle runs of the other modes read, without running PIT, and
#   packs the Gradle dependency cache into <archive>. One job of a CI run does this for the PIT jobs of the run. These
#   jobs read the archive that PIT_DEPENDENCIES names and run Gradle offline, so that they send no requests to Maven
#   Central (ADR 011).
#
# When a minion dies, PIT counts its mutant as detected. If a run passes but PIT lost a minion, the script runs it once
# more and fails if PIT loses a minion again. Each run passes --rerun after each PIT task, because the script finds a
# lost minion in the log of the run. Without --rerun, Gradle skips the task in the second run as up to date, or takes
# the result of an earlier run from the build cache, and the log does not show a lost minion.
set -euo pipefail
# Arrays expand as ${name[@]+"${name[@]}"}, because the bash 3.2 of macOS treats an empty array as unset.

mode=$1 tasks=$2 packages=${3:-} excluded=${4:-}
reports=build/pit-reports
shard=${PIT_SHARD:-1/1}
read -r -a gradleArgs <<< "${PIT_GRADLE_ARGS:-}"
[ -z "${CI:-}" ] || gradleArgs+=(--dependency-verification strict)

if [ "$mode" = dependencies ]; then
    archive=$tasks
    # The tasks that a shard of the mode full runs before PIT, and the classpaths of the PIT tasks
    buildTasks=(:cli:shadowJar testClasses downloadPitDependencies)
    gradle "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
    # After this build, an offline build fails to verify the signatures of some POM and module files, and an online
    # build requests about 200 signature files again. A second build, in a new daemon and with a new project cache,
    # stores the responses in the dependency cache.
    projectCache=$(mktemp -d)
    gradle --no-daemon --project-cache-dir "$projectCache" "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
    rm -rf "$projectCache"
    mkdir -p "$(dirname "$archive")"
    # The Gradle documentation on the read-only dependency cache says to leave out the lock files and gc.properties.
    caches=${GRADLE_USER_HOME:-$HOME/.gradle}/caches
    tar -C "$caches" --exclude='*.lock' --exclude=gc.properties -cf "$archive" modules-2
    exit 0
fi
# The archive from the mode dependencies, which Gradle reads as its read-only dependency cache
if [ -n "${PIT_DEPENDENCIES:-}" ]; then
    readOnlyCache=$(mktemp -d)
    tar -C "$readOnlyCache" -xf "$PIT_DEPENDENCIES"
    export GRADLE_RO_DEP_CACHE=$readOnlyCache
    gradleArgs+=(--offline)
fi
read -r -a taskList <<< "$tasks"
projects=()
for task in "${taskList[@]}"; do
    project=${task#:}
    projects+=("${project%:pitest}")
done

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
[ -z "$includedGlobs" ] || jobProperties+=("-PpitTargets=$includedGlobs")
[ -z "$excludedGlobs" ] || jobProperties+=("-PpitExcluded=$excludedGlobs")

pit() {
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
    echo "pit-job.sh: PIT lost a minion in both runs, so its mutation score is not reliable" >&2
    return 1
}

code_slop() {
    local jars=(cli/build/libs/code-slop-cli-*.jar)
    java -jar "${jars[0]}" "$@"
}

testClasses=()
for project in "${projects[@]}"; do testClasses+=(":$project:testClasses"); done

# Runs PIT over every class in shard $shard of the job, and writes the classes of each subproject, or none, to
# build/pit-shard/<project>. The costs come from the reports in $reports, or from the sizes of the classes.
pitShard() {
    local project classes
    gradle :cli:shadowJar ${testClasses[@]+"${testClasses[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
    mkdir -p build/pit-shard
    for project in "${projects[@]}"; do
        classes=$(code_slop mutation --tool pit --list-shard --shard "$shard" --project "$project" \
            --include "$includedGlobs" --exclude "$excludedGlobs" "$reports/$project.xml")
        echo "$classes" > "build/pit-shard/$project"
        if [ "$classes" = none ]; then
            echo "Shard $shard of the job holds no class of $project."
        else
            echo "PIT over $(tr ',' '\n' <<< "$classes" | wc -l | tr -d ' ') classes of $project in shard $shard."
            pit ":$project:pitest" "-PpitTargets=$classes"
        fi
    done
}

if [ "$mode" = merge ]; then
    count=$packages parts=()
    if [ -f build/pit-parts/key ]; then
        parts=(build/pit-parts/)
    else
        for part in build/pit-parts/*/; do
            [ ! -d "$part" ] || parts+=("$part")
        done
    fi
    if [ "${#parts[@]}" -ne "$count" ]; then
        echo "pit-job.sh: the job has $count shards, but build/pit-parts/ holds the reports of ${#parts[@]}" >&2
        exit 1
    fi
    # ADR-011 shards that split by different reports can leave out a class and put another class in two shards
    if [ "$(cat "${parts[@]/%/key}" | sort -u | wc -l)" -ne 1 ]; then
        echo "pit-job.sh: the shards of the job split its classes by different reports" >&2
        exit 1
    fi
    for project in "${projects[@]}"; do
        twice=$(cat "${parts[@]/%/$project.classes}" | tr ',' '\n' | grep -v '^none$' | sort | uniq -d | head -n 1)
        if [ -n "$twice" ]; then
            echo "pit-job.sh: $twice of $project ran in two shards of the job" >&2
            exit 1
        fi
    done
    rm -rf "$reports"
    mkdir -p "$reports"
    for project in "${projects[@]}"; do
        {
            echo '<?xml version="1.0" encoding="UTF-8"?>'
            echo '<mutations partial="true">'
            cat "${parts[@]/%/$project.xml}" | grep '^<mutation ' || true
            echo '</mutations>'
        } > "$reports/$project.xml"
    done
    exit 0
fi

if [ "$mode" != full ]; then
    echo "pit-job.sh: the mode is full, merge, or dependencies, not $mode" >&2
    exit 64
fi
if [ "$shard" = 1/1 ]; then
    pit "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"}
else
    pitShard
fi
rm -rf "$reports"
mkdir -p "$reports"
echo "${PIT_REPORT_KEY:-}" > "$reports/key"
for project in "${projects[@]}"; do
    classes=$includedGlobs
    [ "$shard" = 1/1 ] || classes=$(cat "build/pit-shard/$project")
    echo "$classes" > "$reports/$project.classes"
    if [ "$classes" = none ]; then
        echo '<mutations/>' > "$reports/$project.xml"
    else
        cp "$project/build/reports/pitest/mutations.xml" "$reports/$project.xml"
    fi
done
