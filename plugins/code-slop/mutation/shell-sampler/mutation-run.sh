#!/usr/bin/env bash
# Mutates shell scripts one line at a time with four operators and runs a test command on each mutant in a worktree:
# nz swaps -n and -z after [ or [[, guard turns "|| cmd" into "|| : cmd" for a command other than true, ret turns
# "return 1" into "return 0", and eq swaps -eq and -ne.
# The tests must pass without a mutant, with exit code 0 and at least one test, and each failing test is recorded as
# "<file>: <name>" where bats names its file. A mutant whose run reports no test, or fails without a failing test, is
# invalid. Usage: mutation-run.sh REPOSITORY OUTPUT WORKERS TEST-COMMAND FILE...
set -uo pipefail
repo=$(cd "$1" && pwd) out=$(mkdir -p "$2" && cd "$2" && pwd) workers=$3 test_command=$4
shift 4
# Prints the failing tests of the TAP on stdin, with the file from the comment "# (in test file <file>, line <n>)".
failures() {
    awk '/^not ok [0-9]+ / { if (name != "") print name; name = $0; sub(/^not ok [0-9]+ /, "", name); next }
        name != "" && /^# \(in test file / {
            file = $0; sub(/^# \(in test file /, "", file); sub(/, line [0-9]+\)$/, "", file)
            print file ": " name; name = ""; next
        }
        /^ok / { if (name != "") print name; name = "" }
        END { if (name != "") print name }'
}
# Whether the TAP in $1 reports at least one test. The match runs in the shell, because with pipefail a pipe into
# grep -q fails when grep stops reading early.
test_line=$'(^|\n)(not )?ok [0-9]+'
tested() {
    [[ $1 =~ $test_line ]]
}
# Adds a detached worktree of HEAD at $1/worktree, or says why it cannot.
worktree() {
    git -C "$repo" worktree add --detach "$1/worktree" HEAD >/dev/null 2>&1 && return 0
    printf 'git worktree add failed in %s, so the tests cannot run.\n' "$repo" >&2
    return 1
}
base=$(mktemp -d) && worktree "$base" || exit 1
tap=$(cd "$base/worktree" && $test_command "$base/worktree" 2>&1)
code=$?
git -C "$repo" worktree remove --force "$base/worktree"
rmdir "$base"
failing=$(printf '%s\n' "$tap" | failures)
if [[ -n $failing ]]; then
    printf 'The tests fail without a mutant, so a failure would not show a kill. Fix them first:\n%s\n' "$failing" >&2
    exit 1
fi
if ((code != 0)) || ! tested "$tap"; then
    printf 'Without a mutant, the test command exits with %s or reports no test, so no run can show a kill:\n%s\n' \
        "$code" "$tap" >&2
    exit 1
fi
: >"$out/candidates"
for f in "$@"; do
    awk -v f="$f" '/^[[:space:]]*#/ {next}
        /\[ -[nz] / {print f "\t" NR "\tnz"}
        {
            rest = $0
            while (match(rest, / \|\| [A-Za-z_][A-Za-z0-9_]*/)) {
                if (substr(rest, RSTART + 4, RLENGTH - 4) != "true") { print f "\t" NR "\tguard"; break }
                rest = substr(rest, RSTART + RLENGTH)
            }
        }
        /return 1/ {print f "\t" NR "\tret"}
        / -eq | -ne / {print f "\t" NR "\teq"}' "$repo/$f" >>"$out/candidates"
done
worker() {
    local w=$1 dir wt n=0 file line op expr status failed tap code
    dir=$(mktemp -d) && worktree "$dir" || return 1
    wt=$dir/worktree
    while IFS=$'\t' read -r file line op; do
        n=$((n + 1))
        ((n % workers == w)) || continue
        case $op in
            nz) expr='if (/\[ -n /) { s/(?<=\[) -n / -z / } else { s/(?<=\[) -z / -n / }' ;;
            guard) expr='s/ \|\| (?!true\b)(?=[A-Za-z_])/ || : /' ;;
            ret) expr='s/return 1/return 0/' ;;
            eq) expr='if (/ -eq /) { s/ -eq / -ne / } else { s/ -ne / -eq / }' ;;
        esac
        perl -pi -e "\$. == $line and do { $expr }" "$wt/$file"
        if git -C "$wt" diff --quiet; then
            status=unchanged failed=''
        else
            tap=$(cd "$wt" && $test_command "$wt" 2>&1)
            code=$?
            failed=$(printf '%s\n' "$tap" | failures | paste -sd '|' -)
            if [[ -n $failed ]]; then
                status=killed
            elif ((code == 0)) && tested "$tap"; then
                status=survived
            else
                status=invalid
            fi
        fi
        # A tab of the mutated line would shift the fields of the row, so it becomes a space.
        printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$file" "$line" "$op" "$status" \
            "$(sed -n "${line}p" "$wt/$file" | tr '\t' ' ' | sed 's/^ *//')" "$failed" >>"$out/result.$w"
        git -C "$wt" show "HEAD:$file" >"$wt/$file"
    done <"$out/candidates"
    git -C "$repo" worktree remove --force "$wt"
    rmdir "$dir"
}
rm -f "$out"/result.*
pids=()
for ((w = 0; w < workers; w++)); do
    worker "$w" &
    pids+=("$!")
done
stopped=0
for pid in "${pids[@]}"; do wait "$pid" || stopped=1; done
git -C "$repo" worktree prune
((stopped == 0)) || exit 1
cat "$out"/result.* | sort -t$'\t' -k1,1 -k2,2n >"$out/results.tsv"
cut -f4 "$out/results.tsv" | sort | uniq -c
