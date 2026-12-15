#!/usr/bin/env bash
# Runs PIT over the mutants on the lines that a change adds or modifies, which must pass before a pull request
# (ADR 021):
#
#   scripts/pit-lines.sh [<base>]
#
# <base> is the merge base of HEAD and origin/main by default. The script reads `git diff -U0 <base>` of the Kotlin
# files below src/main/kotlin of each subproject that runs PIT. The diff compares the base with the working tree, so a
# new file counts once Git tracks it. For each subproject with changed lines, the script writes the line ranges into
# build/pit-lines/<subproject>.lines and runs PIT over the classes compiled from the changed files. PIT runs with 2
# threads, a daemon registry of its own, and the thresholds 90 for the mutation score and the test strength. A table per
# class follows, in which killed counts what PIT detects: killed, timed out, or ended by an error of its minion.
# PIT_GRADLE_ARGS holds extra arguments for Gradle. The script exits 1 when a PIT task fails, such as below a threshold.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

base=${1:-$(git merge-base origin/main HEAD)}
out=build/pit-lines
read -r -a extra <<< "${PIT_GRADLE_ARGS:-}"
gradleArgs=("-Dorg.gradle.daemon.registry.base=$PWD/$out/daemon" ${extra[@]+"${extra[@]}"})
mkdir -p "$out"
rm -f "$out"/*.ranges "$out"/*.lines "$out"/*.classes

# Prints `<path> <first>-<last>` for each hunk of the diff that adds lines to a main Kotlin file of the subproject $1.
changedLines() {
    git diff -U0 -M --no-color --no-ext-diff --src-prefix=a/ --dst-prefix=b/ "$base" -- "$1/src/main/kotlin/*.kt" |
        awk '/^diff --git / { header = 1; file = "" }
            header && /^\+\+\+ / { file = ($2 == "/dev/null") ? "" : substr($0, 7) }
            /^@@ / { header = 0; sub(/^\+/, "", $3); n = split($3, part, ","); count = (n > 1) ? part[2] : 1
                if (file != "" && count > 0) print file, part[1] "-" (part[1] + count - 1) }'
}

projects=() compileTasks=()
for build in */build.gradle.kts; do
    grep -q 'pitest-conventions' "$build" || continue
    project=${build%%/*}
    changedLines "$project" > "$out/$project.ranges"
    [ ! -s "$out/$project.ranges" ] || { projects+=("$project"); compileTasks+=(":$project:classes"); }
done
if [ "${#projects[@]}" -eq 0 ]; then
    echo "No line of a main Kotlin file of a subproject with PIT changed since $base."
    exit 0
fi
gradle "${gradleArgs[@]}" "${compileTasks[@]}"

failed=0
for project in "${projects[@]}"; do
    # Each class as `<package path>/<source file> <class>`, so that its first field has the form of the line ranges
    find "$project/build/classes/kotlin/main" -name '*.class' -print0 | xargs -0 javap |
        awk '/^Compiled from "/ { source = substr($0, 16, length($0) - 16); next }
            source != "" && match($0, /(class|interface) [^ <{]+/) {
                name = substr($0, RSTART, RLENGTH); sub(/^[a-z]+ /, "", name); dir = name
                if (!sub(/\.[^.]*$/, "", dir)) dir = ""
                gsub(/\./, "/", dir); print (dir == "" ? "" : dir "/") source, name; source = "" }' \
        > "$out/$project.classes"
    while read -r path range; do
        package=$(sed -n '/^package /{s/^package \([A-Za-z0-9_.]*\).*/\1/p;q;}' "$path")
        echo "${package:+${package//.//}/}${path##*/} $range"
    done < "$out/$project.ranges" |
        awk 'NR == FNR { compiled[$1] = 1; next } $1 in compiled' "$out/$project.classes" - > "$out/$project.lines"
    targets=$(awk 'NR == FNR { changed[$1] = 1; next } $1 in changed { print $2 }' "$out/$project.lines" \
        "$out/$project.classes" | paste -sd , -)
    report=$project/build/reports/pitest/mutations.xml
    rm -f "$report"
    if [ -z "$targets" ]; then
        echo "No class of $project was compiled from a changed file."
        continue
    fi
    gradle "${gradleArgs[@]}" ":$project:pitest" "-PpitLines=$out/$project.lines" "-PpitTargets=$targets" \
        -PpitThreads=2 -PmutationThreshold=90 -PtestStrengthThreshold=90 || failed=1
    if [ ! -f "$report" ]; then
        echo "PIT wrote no report for $project."
        failed=1
        continue
    fi
    printf '\n%-70s %8s %8s %8s %11s %7s %9s\n' "Class of $project" mutants killed survived "no coverage" score strength
    awk 'function row(name, total, killed, uncovered) {
            covered = total - uncovered
            return sprintf("%-70s %8d %8d %8d %11d %6.1f%% %8.1f%%", name, total, killed, covered - killed, uncovered,
                total ? 100 * killed / total : 100, covered ? 100 * killed / covered : 100)
        }
        /^<mutation / {
            match($0, /<mutatedClass>[^<$]*/); name = substr($0, RSTART + 14, RLENGTH - 14); total[name]++; all++
            if ($0 ~ /detected=.true/) { killed[name]++; allKilled++ }
            else if ($0 ~ /status=.NO_COVERAGE/) { uncovered[name]++; allUncovered++ }
        }
        END {
            for (name in total) print row(name, total[name], killed[name], uncovered[name]) | "sort"
            close("sort"); print row("all classes", all, allKilled, allUncovered)
        }' "$report"
done
exit "$failed"
