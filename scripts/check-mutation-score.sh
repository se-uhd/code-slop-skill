#!/usr/bin/env bash
# Runs PIT over the mutants on the lines that a change adds or modifies, which must pass before a pull request
# (ADR 012):
#
#   scripts/check-mutation-score.sh [<base>]
#
# <base> is the merge base of HEAD and origin/main by default. The script reads `git diff -U0 <base>` of the Kotlin
# files below src/main/kotlin of each subproject that runs PIT. The diff compares the base with the working tree, so a
# new file counts once Git tracks it. For each subproject with changed lines, the script writes the line ranges into
# build/pitest-lines/<subproject>.lines and runs PIT over the classes compiled from the changed files. PIT runs with one
# thread per two processors (ADR 010), a daemon registry of its own, and the thresholds 90 for the mutation score and
# the test strength (ADR 007). When mutants time out or end their minion with an error, PIT runs the classes of these
# mutants again over their lines, without the history and with the thresholds 0. Each of these mutants takes the status
# of that rerun, so that it counts as killed only when PIT detects it again (ADR 024).
# The HTML report keeps the first run. A table per class follows, in which killed counts what PIT detects: killed, timed
# out, or ended by an error of its minion. The script checks the thresholds over the statuses of the table.
#
# Each run keeps its results in build/pitest-lines/history/<subproject>.history, and the next run takes from that file
# the result of each mutant whose class did not change and whose tests of both runs reach no changed class (ADR 024). It
# runs the other mutants again. A change of a file outside the Kotlin sources of the subproject, such as a resource, a
# document, or a build file, makes the next run analyse every mutant again, and so does
# `rm -r build/pitest-lines/history`.
#
# PITEST_GRADLE_ARGS holds extra arguments for Gradle. The script exits 1 when a PIT task fails, such as below a
# threshold.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

base=${1:-$(git merge-base origin/main HEAD)}
out=build/pitest-lines
read -r -a extra <<< "${PITEST_GRADLE_ARGS:-}"
gradleArgs=("-Dorg.gradle.daemon.registry.base=$PWD/$out/daemon" ${extra[@]+"${extra[@]}"})
threads=$(($(getconf _NPROCESSORS_ONLN) / 2))
[ "$threads" -ge 1 ] || threads=1
minimum=90
# The statuses that the load of the machine can cause (ADR 024): a timeout, and a minion that ended with an error.
uncertain="status='(TIMED_OUT|RUN_ERROR)'"
mkdir -p "$out"
rm -f "$out"/*.ranges "$out"/*.lines "$out"/*.classes "$out"/*.rerun "$out"/*.rerun.xml

# Runs the classes of the mutants with a status of $uncertain in the report $2 of the subproject $1 again over the lines
# of these mutants, without the history, and gives each of them the status of the rerun in the report. The rerun has the
# thresholds 0, because the script checks the thresholds over the statuses of the whole report. It returns 1 when the
# rerun fails, writes no report, or lacks one of these mutants. The rest of the report and the HTML report stay those
# of the first run.
rerunMutants() {
    local project=$1 report=$2 reports first rerun targets
    reports=$(dirname "$report")
    first=$out/$project.first
    rerun=$out/$project.rerun.xml
    awk -v uncertain="$uncertain" '/^<mutation / && $0 ~ uncertain {
            match($0, /<mutatedClass>[^<]*/); dir = substr($0, RSTART + 14, RLENGTH - 14)
            match($0, /<sourceFile>[^<]*/); source = substr($0, RSTART + 12, RLENGTH - 12)
            match($0, /<lineNumber>[^<]*/); line = substr($0, RSTART + 12, RLENGTH - 12)
            if (!sub(/\.[^.]*$/, "", dir)) dir = ""
            gsub(/\./, "/", dir); print (dir == "" ? "" : dir "/") source, line }' "$report" |
        sort -u > "$out/$project.rerun"
    targets=$(grep -E "$uncertain" "$report" | sed 's/.*<mutatedClass>\([^<]*\)<.*/\1/' | sort -u | paste -sd , -)
    rm -rf "$first"
    mv "$reports" "$first"
    local ran=0
    gradle "${gradleArgs[@]}" ":$project:pitest" --rerun "-PpitestLines=$out/$project.rerun" \
        "-PpitestTargets=$targets" "-PpitestThreads=$threads" -PmutationThreshold=0 -PtestStrengthThreshold=0 &&
        [ -f "$reports/mutations.xml" ] && mv "$reports/mutations.xml" "$rerun" && ran=1
    rm -rf "$reports"
    mv "$first" "$reports"
    [ "$ran" = 1 ] || { echo "The rerun of the timed-out mutants and the lost minions of $project failed."; return 1; }
    awk -v uncertain="$uncertain" 'function key(line, rest) {
            rest = substr(line, index(line, "<sourceFile>")); return substr(rest, 1, index(rest, "<killingTest") - 1)
        }
        FILENAME == ARGV[1] { if (/^<mutation /) again[key($0)] = $0; next }
        /^<mutation / && $0 ~ uncertain { if (key($0) in again) $0 = again[key($0)]; else missing++ }
        { print }
        END { exit (missing > 0) }' "$rerun" "$report" > "$out/$project.merged.xml" || {
        rm -f "$out/$project.merged.xml"
        echo "The rerun of the timed-out mutants and the lost minions of $project lacks a mutant."
        return 1
    }
    mv "$out/$project.merged.xml" "$report"
}

# Prints the SHA-256 of the files of the checkout that Git does not ignore, except the Kotlin sources of the subproject
# $1, whose classes the history compares one by one, together with the Java version and PITEST_GRADLE_ARGS (ADR 024).
fingerprint() {
    {
        java -version 2>&1
        printf '%s\n' "${PITEST_GRADLE_ARGS:-}"
        git ls-files -z -co --exclude-standard -- . ":(exclude)$1/src/main/kotlin" ":(exclude)$1/src/test/kotlin" |
            xargs -0 shasum -a 256 2>&1
    } | shasum -a 256 | cut -d ' ' -f 1
}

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
    gradle "${gradleArgs[@]}" ":$project:pitest" "-PpitestLines=$out/$project.lines" "-PpitestTargets=$targets" \
        "-PpitestHistory=$out/history/$project.history" "-PpitestFingerprint=$(fingerprint "$project")" \
        "-PpitestThreads=$threads" "-PmutationThreshold=$minimum" "-PtestStrengthThreshold=$minimum" || failed=1
    if [ ! -f "$report" ]; then
        echo "PIT wrote no report for $project."
        failed=1
        continue
    fi
    if grep -qE "$uncertain" "$report"; then
        rerunMutants "$project" "$report" || failed=1
    fi
    printf '\n%-70s %8s %8s %8s %11s %7s %9s\n' "Class of $project" mutants killed survived "no coverage" score strength
    awk -v minimum="$minimum" 'function row(name, total, killed, uncovered) {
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
            exit (100 * allKilled < minimum * all || 100 * allKilled < minimum * (all - allUncovered))
        }' "$report" || {
        echo "The mutants of $project stay below the threshold $minimum for the mutation score or the test strength."
        failed=1
    }
done
exit "$failed"
