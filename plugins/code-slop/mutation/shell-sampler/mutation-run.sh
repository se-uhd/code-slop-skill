#!/usr/bin/env bash
# Runs the shell sampler of code-slop, `code-slop mutation --tool shell-sampler --run`, over the shell scripts and jq
# modules FILE..., or over those that changed since the commit REV. The test command gets the test files of a mutant as
# its arguments and prints TAP, and the sampler writes OUTPUT/results.tsv (README.md). The jar is the file or the
# directory in CODE_SLOP_JAR, or else the jar of `mise where http:code-slop-cli`.
# Usage: mutation-run.sh REPOSITORY OUTPUT WORKERS TEST-COMMAND (FILE... | --since REV)
set -uo pipefail
if (($# < 5)); then
    printf 'Usage: %s REPOSITORY OUTPUT WORKERS TEST-COMMAND (FILE... | --since REV)\n' "$0" >&2
    exit 2
fi
repo=$1 out=$2 workers=$3 tests=$4
shift 4
jar=${CODE_SLOP_JAR:-$(mise where http:code-slop-cli 2>/dev/null)}
if [[ -d $jar ]]; then
    for candidate in "$jar"/code-slop-cli*.jar; do
        [[ -f $candidate ]] && jar=$candidate
    done
fi
if [[ ! -f $jar ]]; then
    printf 'The jar of code-slop is missing. Set CODE_SLOP_JAR, or pin http:code-slop-cli with mise.\n' >&2
    exit 1
fi
if [[ $1 == --since ]]; then
    targets=(--since "${2:?--since needs a commit}")
else
    targets=(--files "$(IFS=,; printf '%s' "$*")")
fi
mkdir -p "$out" || exit 1
exec java -jar "$jar" mutation --tool shell-sampler --run --root "$repo" --workers "$workers" --tests "$tests" \
    "${targets[@]}" "$out/results.tsv"
