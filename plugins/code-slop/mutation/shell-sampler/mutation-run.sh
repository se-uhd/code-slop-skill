#!/usr/bin/env bash
# Mutates shell scripts one line at a time with four operators (nz: -n <-> -z, guard: "|| die" -> "|| : die", ret:
# "return 1" -> "return 0", eq: -eq <-> -ne) and runs a test command on each mutant in a worktree.
# The tests must pass without a mutant, and each failing test is recorded as "<file>: <name>" where bats names its file.
# Usage: mutation-run.sh REPOSITORY OUTPUT WORKERS TEST-COMMAND FILE...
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
base=$(mktemp -d)/worktree
git -C "$repo" worktree add --detach "$base" HEAD >/dev/null 2>&1
failing=$(cd "$base" && $test_command "$base" 2>&1 | failures)
git -C "$repo" worktree remove --force "$base"
if [[ -n $failing ]]; then
    printf 'The tests fail without a mutant, so a failure would not show a kill. Fix them first:\n%s\n' "$failing" >&2
    exit 1
fi
: >"$out/candidates"
for f in "$@"; do
    awk -v f="$f" '/^[[:space:]]*#/ {next}
        /\[\[ -n / || /\[\[ -z / {print f "\t" NR "\tnz"}
        / \|\| die / {print f "\t" NR "\tguard"}
        /return 1/ {print f "\t" NR "\tret"}
        / -eq | -ne / {print f "\t" NR "\teq"}' "$repo/$f" >>"$out/candidates"
done
worker() {
    local w=$1 wt n=0 file line op expr status failed
    wt=$(mktemp -d)/worktree
    git -C "$repo" worktree add --detach "$wt" HEAD >/dev/null 2>&1
    while IFS=$'\t' read -r file line op; do
        n=$((n + 1))
        ((n % workers == w)) || continue
        case $op in
            nz) expr='if (/\[\[ -n /) { s/\[\[ -n /[[ -z / } else { s/\[\[ -z /[[ -n / }' ;;
            guard) expr='s/ \|\| die / || : die /' ;;
            ret) expr='s/return 1/return 0/' ;;
            eq) expr='if (/ -eq /) { s/ -eq / -ne / } else { s/ -ne / -eq / }' ;;
        esac
        perl -pi -e "\$. == $line and do { $expr }" "$wt/$file"
        if git -C "$wt" diff --quiet; then
            status=unchanged failed=''
        else
            failed=$(cd "$wt" && $test_command "$wt" 2>&1 | failures | paste -sd '|' -)
            if [[ -n $failed ]]; then status=killed; else status=survived; fi
        fi
        # A tab of the mutated line would shift the fields of the row, so it becomes a space.
        printf '%s\t%s\t%s\t%s\t%s\t%s\n' "$file" "$line" "$op" "$status" \
            "$(sed -n "${line}p" "$wt/$file" | tr '\t' ' ' | sed 's/^ *//')" "$failed" >>"$out/result.$w"
        git -C "$wt" show "HEAD:$file" >"$wt/$file"
    done <"$out/candidates"
    git -C "$repo" worktree remove --force "$wt"
}
rm -f "$out"/result.*
for ((w = 0; w < workers; w++)); do worker "$w" & done
wait
git -C "$repo" worktree prune
cat "$out"/result.* | sort -t$'\t' -k1,1 -k2,2n >"$out/results.tsv"
cut -f4 "$out/results.tsv" | sort | uniq -c
