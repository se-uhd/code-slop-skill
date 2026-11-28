#!/usr/bin/env bash
# Runs one job of PIT as .github/workflows/pitest.yml does (ADR 011):
#
#   scripts/pit-job.sh <full|changed> "<tasks>" ["<packages>"] ["<excluded packages>"]
#
# <tasks> are the PIT tasks of the job, such as ":cli:pitest" or ":detekt:pitest :models:pitest". The packages of cli
# that the job takes or leaves out are names such as "checks" or "catalog hook". PIT_GRADLE_ARGS holds more arguments
# for Gradle, such as --dependency-verification strict.
#
# - full runs PIT over every class of the job with the full mutation matrix. It then keeps the report of each
#   subproject, the classes of the job without a mutant, and the commit of the run in build/pit-reports/, which CI keeps
#   for the runs of later changes.
# - changed runs PIT over the classes that the change since the commit in build/pit-reports/ can affect, as
#   `code-slop mutation --targets` chooses them from the report. The commit has to be an ancestor of PIT_BASE (default
#   HEAD), such as the base branch of a pull request. Without a report, it runs PIT over every class of the job, without
#   the full matrix.
set -euo pipefail
# The arrays expand as ${name[@]+"${name[@]}"}, because bash 3.2 of macOS treats an empty array as unset.

mode=$1 tasks=$2 packages=${3:-} excluded=${4:-}
reports=build/pit-reports
subprojects=(cli detekt models)
# The files that no class, test, or build of a subproject reads, so that a change of them affects no mutant.
unread='docs/**,.github/**,scripts/**,README.md,CHANGELOG.md,GLOSSARY.md,AGENTS.md,CLAUDE.md,LICENSE,qodana.yaml'
read -r -a gradleArgs <<< "${PIT_GRADLE_ARGS:-}"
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
included=$(globs "$packages")
left=$(globs "$excluded")

# The properties that limit PIT to the classes of the job.
jobProperties=()
[ -z "$included" ] || jobProperties+=("-PpitTargets=$included")
[ -z "$left" ] || jobProperties+=("-PpitExcluded=$left")

code_slop() {
    local jars=(cli/build/libs/code-slop-cli-*.jar)
    java -jar "${jars[0]}" "$@"
}

if [ "$mode" = full ]; then
    gradle :cli:shadowJar "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"} -PpitFullMatrix=true \
        ${gradleArgs[@]+"${gradleArgs[@]}"}
    rm -rf "$reports"
    mkdir -p "$reports"
    for project in "${projects[@]}"; do
        cp "$project/build/reports/pitest/mutations.xml" "$reports/$project.xml"
        code_slop mutation --tool pit --list-unmutated --project "$project" --include "$included" --exclude "$left" \
            "$reports/$project.xml" > "$reports/$project.unmutated"
    done
    git rev-parse HEAD > "$reports/commit"
    exit 0
fi

if [ "$mode" != changed ]; then
    echo "pit-job.sh: the mode is full or changed, not $mode" >&2
    exit 64
fi

if [ ! -s "$reports/commit" ]; then
    echo "No report of a full run, so PIT runs over every class of the job."
    gradle "${taskList[@]}" ${jobProperties[@]+"${jobProperties[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
    exit 0
fi

commit=$(cat "$reports/commit")
testClasses=()
for project in "${projects[@]}"; do testClasses+=(":$project:testClasses"); done
gradle :cli:shadowJar ${testClasses[@]+"${testClasses[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
for project in "${projects[@]}"; do
    others=()
    for subproject in "${subprojects[@]}"; do
        [ "$subproject" = "$project" ] || others+=("$subproject/**")
    done
    ignored="$unread,$(IFS=,; echo "${others[*]-}")"
    targets=$(code_slop mutation --tool pit --targets --since "$commit" --base "${PIT_BASE:-HEAD}" \
        --project "$project" --include "$included" --exclude "$left" --ignore "$ignored" \
        --unmutated "$reports/$project.unmutated" "$reports/$project.xml")
    case "$targets" in
        none)
            echo "The change since $commit affects no class of $project in this job."
            ;;
        all)
            gradle ":$project:pitest" ${jobProperties[@]+"${jobProperties[@]}"} ${gradleArgs[@]+"${gradleArgs[@]}"}
            ;;
        *)
            echo "PIT over $(tr ',' '\n' <<< "$targets" | wc -l | tr -d ' ') classes of $project that the change affects."
            gradle ":$project:pitest" "-PpitTargets=$targets" ${gradleArgs[@]+"${gradleArgs[@]}"}
            ;;
    esac
done
