#!/usr/bin/env bash
# Runs one job of PIT as .github/workflows/pitest.yml does (ADR 011):
#
#   scripts/pit-job.sh <full|changed> "<tasks>" ["<packages>"] ["<excluded packages>"]
#   scripts/pit-job.sh merge "<tasks>" <shards>
#   scripts/pit-job.sh reads "<tasks>"
#   scripts/pit-job.sh local "<tasks>" "<classes>"
#   scripts/pit-job.sh dependencies <archive>
#
# <tasks> are the PIT tasks of the job, such as ":cli:pitest" or ":detekt:pitest :models:pitest". The packages of cli
# that the job takes or leaves out are names such as "checks" or "catalog hook". PIT_GRADLE_ARGS holds more arguments
# for Gradle. When CI is set, Gradle verifies the dependencies strictly (ADR 002). PIT_SHARD, such as 2/3, runs one
# shard of the job: the classes that `code-slop mutation --list-shard` gives it from the costs in the report of the
# last full run in build/pit-reports/ (ADR 011). PIT_REPORT_KEY names that report, the same for all shards of a job.
#
# - full runs PIT over every class of the job. It then keeps the report of each subproject, the classes of the job
#   without a mutant, the commit of the run, and its mise.toml in build/pit-reports/, which CI keeps for the runs of
#   later changes. The report names the first test that killed a mutant, which is enough for the choice of the classes
#   of a change (docs/mutation-testing.md).
# - changed runs PIT over the classes that the change since the commit in build/pit-reports/ can affect, as
#   `code-slop mutation --targets` chooses them from the report and the record of the reads. The commit has to be an
#   ancestor of PIT_BASE (default HEAD), such as the base branch of a pull request. With the record, PIT runs only the
#   test classes that can cover these classes. Without a report, it runs PIT over every class of the job with every
#   test. A change of mise.toml in comment lines, blank lines, and the pins of $unreadTools affects only the tests that
#   read it, and any other change of mise.toml affects every class.
# - merge joins the reports that the <shards> shards of a full run of the job keep in build/pit-parts/<shard>/ into the
#   report of the job in build/pit-reports/, which CI keeps for the runs of later changes. A single report can also be
#   in build/pit-parts/ itself, where actions/download-artifact puts the files of an artifact when a pattern matches
#   only that one. It fails unless all shards split by the same report and no class ran in two shards. It adds the
#   record of the reads of each subproject from build/pit-reads/ when that folder holds it.
# - reads runs the tests of each subproject once more in the task testReads, which records the files that each test
#   class reads and the classes that it loads. It writes the record of the reads to build/pit-reads/ (ADR 020).
# - local runs PIT over <classes>, globs such as "de.seuhd.codeslop.cli.mutation.pit.PitTargets*", with the test
#   classes that load one of them. It records the reads of the tests of this checkout first, in build/pit-local/.
# - dependencies downloads the dependencies that the Gradle runs of the other modes read, without a run of PIT, and
#   packs the dependency cache of Gradle into <archive>. One job of a CI run does this for its jobs of PIT. These jobs
#   read the archive that PIT_DEPENDENCIES names and run Gradle offline, so that they send no request to Maven Central
#   (ADR 011).
#
# PIT counts the mutant of a minion that died as detected. When a run passes and PIT lost a minion, the script runs it
# once more, and fails when PIT loses a minion again. Each run passes --rerun after each PIT task, because the check
# reads the log of the run. Without it, Gradle skips the task of the second run as up to date, or takes the result of
# an earlier run from the build cache, and the log does not show a lost minion.
set -euo pipefail
# The arrays expand as ${name[@]+"${name[@]}"}, because bash 3.2 of macOS treats an empty array as unset.

mode=$1 tasks=$2 packages=${3:-} excluded=${4:-}
reports=build/pit-reports
shard=${PIT_SHARD:-1/1}
subprojects=(cli detekt models)
# The files that no build of a subproject reads. The record of the reads shows which of them the tests read, and a
# change of the others affects no mutant.
unread='docs/**,.github/**,scripts/**,README.md,CHANGELOG.md,GLOSSARY.md,AGENTS.md,CLAUDE.md,LICENSE,qodana.yaml'
# The tools of mise.toml that no build, test, or run of PIT starts or reads: the checks of the workflows, and the
# release of code-slop that .githooks/pre-push runs, whose pin moves after each release. Each has its pin on one line.
unreadTools='actionlint|zizmor|shellcheck|http:code-slop-cli'
read -r -a gradleArgs <<< "${PIT_GRADLE_ARGS:-}"
[ -z "${CI:-}" ] || gradleArgs+=(--dependency-verification strict)

if [ "$mode" = dependencies ]; then
    archive=$tasks
    # The tasks of full and changed before PIT, and the classpaths of the PIT tasks
    buildTasks=(:cli:shadowJar testClasses downloadPitDependencies)
    gradle "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
    # After this build, a build offline fails to verify the signatures of some POM and module files, and a build online
    # requests about 200 signature files again. A second build, in a new daemon and with a new cache of the project,
    # keeps the answers in the dependency cache.
    projectCache=$(mktemp -d)
    gradle --no-daemon --project-cache-dir "$projectCache" "${buildTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
    rm -rf "$projectCache"
    mkdir -p "$(dirname "$archive")"
    # The documentation of Gradle on the read-only dependency cache leaves out the lock files and gc.properties.
    caches=${GRADLE_USER_HOME:-$HOME/.gradle}/caches
    tar -C "$caches" --exclude='*.lock' --exclude=gc.properties -cf "$archive" modules-2
    exit 0
fi
# The archive of the mode dependencies, which Gradle reads as its read-only dependency cache
if [ -n "${PIT_DEPENDENCIES:-}" ]; then
    readOnlyCache=$(mktemp -d)
    tar -C "$readOnlyCache" -xf "$PIT_DEPENDENCIES"
    export GRADLE_RO_DEP_CACHE=$readOnlyCache
    gradleArgs+=(--offline)
fi
read -r -a taskList <<< "$tasks"
projects=()
traceTasks=()
for task in "${taskList[@]}"; do
    project=${task#:}
    projects+=("${project%:pitest}")
    traceTasks+=(":${project%:pitest}:testReads")
done

globs() {
    [ -n "$1" ] || return 0
    local names
    read -r -a names <<< "$1"
    printf 'de.seuhd.codeslop.cli.%s.*\n' "${names[@]}" | paste -sd , -
}
included=$(globs "$packages")
left=$(globs "$excluded")

# The properties that limit PIT to the classes of the job.
jobProperties=()
[ -z "$included" ] || jobProperties+=("-PpitTargets=$included")
[ -z "$left" ] || jobProperties+=("-PpitExcluded=$left")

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

# The lines of the mise.toml $1 that a build or a test can read: all lines but the comment lines, the blank lines, and
# the pins of $unreadTools in the table [tools].
miseSettings() {
    awk -v unread="^[\"]?($unreadTools)[\"]?[[:space:]]*=" '
        /^[[:space:]]*\[/ { table = $0 }
        /^[[:space:]]*(#|$)/ { next }
        table ~ /^\[tools\][[:space:]]*(#.*)?$/ && $0 ~ unread { next }
        { print }
    ' "$1"
}

# Whether the mise.toml files $1 and $2 hold the same settings. A file with a multi-line string differs, since a line in
# the string can look like a comment or a pin.
sameMise() {
    ! grep -qF -e '"""' -e "'''" "$1" "$2" && [ "$(miseSettings "$1")" = "$(miseSettings "$2")" ]
}

code_slop() {
    local jars=(cli/build/libs/code-slop-cli-*.jar)
    java -jar "${jars[0]}" "$@"
}

testClasses=()
for project in "${projects[@]}"; do testClasses+=(":$project:testClasses"); done

# Runs PIT over every class of the shard $shard of the job, and writes the classes of each subproject to
# build/pit-shard/<project>, or none. The costs come from the reports in $reports, or from the sizes of the classes.
pitShard() {
    local project classes
    gradle :cli:shadowJar ${testClasses[@]+"${testClasses[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
    mkdir -p build/pit-shard
    for project in "${projects[@]}"; do
        classes=$(code_slop mutation --tool pit --list-shard --shard "$shard" --project "$project" \
            --include "$included" --exclude "$left" "$reports/$project.xml")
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
    if [ -f build/pit-parts/commit ]; then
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
    if [ "$(cat "${parts[@]/%/commit}" | sort -u | wc -l)" -ne 1 ]; then
        echo "pit-job.sh: the shards of the job ran on different commits" >&2
        exit 1
    fi
    # ADR-011 shards that split by different reports can leave a class in no shard, and they put another in two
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
        cat "${parts[@]/%/$project.unmutated}" | sort -u > "$reports/$project.unmutated"
        [ ! -f "build/pit-reads/$project.reads" ] || cp "build/pit-reads/$project.reads" "$reports/"
    done
    cp "${parts[0]}commit" "${parts[0]}mise.toml" "$reports/"
    exit 0
fi

# Writes the record of the reads of each subproject to $1/<project>.reads, from a new run of testReads.
recordReads() {
    local project
    gradle :cli:shadowJar "${traceTasks[@]}" ${gradleArgs[@]+"${gradleArgs[@]}"}
    mkdir -p "$1"
    for project in "${projects[@]}"; do
        code_slop mutation --tool pit --list-reads --project "$project" "$project/build/test-reads" > "$1/$project.reads"
    done
}

if [ "$mode" = reads ]; then
    recordReads build/pit-reads
    exit 0
fi

# The tests of a run of PIT for -PpitTests: the test classes in $1 that load a class of the globs $3 in the subproject
# $2, or every test when the list is empty.
pitTests() {
    local tests
    tests=$(code_slop mutation --tool pit --list-tests --project "$2" --include "$3" "$1")
    [ -z "$tests" ] || echo "-PpitTests=$tests"
}

if [ "$mode" = local ]; then
    classes=$packages
    recordReads build/pit-local
    for project in "${projects[@]}"; do
        testProperty=$(pitTests "build/pit-local/$project.reads" "$project" "$classes")
        pit ":$project:pitest" "-PpitTargets=$classes" ${testProperty:+"$testProperty"}
    done
    exit 0
fi

if [ "$mode" = full ]; then
    if [ "$shard" = 1/1 ]; then
        pit :cli:shadowJar "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"}
    else
        pitShard
    fi
    rm -rf "$reports"
    mkdir -p "$reports"
    echo "${PIT_REPORT_KEY:-}" > "$reports/key"
    for project in "${projects[@]}"; do
        classes=$included
        [ "$shard" = 1/1 ] || classes=$(cat "build/pit-shard/$project")
        echo "$classes" > "$reports/$project.classes"
        if [ "$classes" = none ]; then
            echo '<mutations/>' > "$reports/$project.xml"
            : > "$reports/$project.unmutated"
            continue
        fi
        cp "$project/build/reports/pitest/mutations.xml" "$reports/$project.xml"
        code_slop mutation --tool pit --list-unmutated --project "$project" --include "$classes" --exclude "$left" \
            "$reports/$project.xml" > "$reports/$project.unmutated"
    done
    git rev-parse HEAD > "$reports/commit"
    cp mise.toml "$reports/mise.toml"
    exit 0
fi

if [ "$mode" != changed ]; then
    echo "pit-job.sh: the mode is full, changed, merge, reads, local, or dependencies, not $mode" >&2
    exit 64
fi

if [ ! -s "$reports/commit" ]; then
    echo "No report of a full run, so PIT runs over every class of the job, or of the shard $shard."
    if [ "$shard" = 1/1 ]; then
        pit "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"}
    else
        pitShard
    fi
    exit 0
fi

commit=$(cat "$reports/commit")
# A change of mise.toml that keeps the settings of the report, such as a new pin of code-slop, changes no build, so it
# affects only the tests that read mise.toml.
unchangedMise=
if [ -s "$reports/mise.toml" ] && sameMise mise.toml "$reports/mise.toml"; then
    unchangedMise=,mise.toml
fi
gradle :cli:shadowJar ${testClasses[@]+"${testClasses[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
for project in "${projects[@]}"; do
    others=()
    for subproject in "${subprojects[@]}"; do
        [ "$subproject" = "$project" ] || others+=("$subproject/**")
    done
    ignored="$unread$unchangedMise,$(IFS=,; echo "${others[*]-}")"
    # The record shows how a changed file reaches the tests, but not how new settings of mise.toml, such as a new JDK,
    # change the build. Without the record, the choice runs every class after such a change of mise.toml.
    reads=()
    if [ -n "$unchangedMise" ] && [ -f "$reports/$project.reads" ]; then reads=(--reads "$reports/$project.reads"); fi
    testsFile=$(mktemp)
    targets=$(code_slop mutation --tool pit --targets --since "$commit" --base "${PIT_BASE:-HEAD}" \
        --project "$project" --include "$included" --exclude "$left" --ignore "$ignored" --shard "$shard" \
        --unmutated "$reports/$project.unmutated" ${reads[@]+"${reads[@]}"} --tests-file "$testsFile" \
        "$reports/$project.xml")
    tests=$(cat "$testsFile")
    rm -f "$testsFile"
    case "$targets" in
        none)
            if [ "$shard" = 1/1 ]; then
                echo "The change since $commit affects no class of $project in this job."
            else
                echo "The change since $commit affects no class of $project in shard $shard of this job."
            fi
            ;;
        all)
            pit ":$project:pitest" ${jobProperties[@]+"${jobProperties[@]}"}
            ;;
        *)
            echo "PIT over $(tr ',' '\n' <<< "$targets" | wc -l | tr -d ' ') classes of $project that the change affects."
            pit ":$project:pitest" "-PpitTargets=$targets" ${tests:+"-PpitTests=$tests"}
            ;;
    esac
done
