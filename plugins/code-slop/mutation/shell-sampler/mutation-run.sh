#!/usr/bin/env bash
# Runs the shell sampler of code-slop, `code-slop mutation --tool shell-sampler --run`, over the shell scripts and jq
# modules FILE..., or over those that changed since the commit REV. The test command gets the test files of a mutant as
# its arguments and prints TAP, and the sampler writes OUTPUT/results.tsv (README.md). The runner code-slop.sh of
# code-slop starts the jar that CODE_SLOP_JAR or the mise configuration of REPOSITORY names, and `code-slop vendor`
# writes the path of the runner relative to this script into its copy.
# Usage: mutation-run.sh REPOSITORY OUTPUT WORKERS TEST-COMMAND (FILE... | --since REV)
set -uo pipefail
if (($# < 5)); then
    printf 'Usage: %s REPOSITORY OUTPUT WORKERS TEST-COMMAND (FILE... | --since REV)\n' "$0" >&2
    exit 2
fi
repo=$1 out=$2 workers=$3 tests=$4
shift 4
if [[ $1 == --since ]]; then
    targets=(--since "${2:?--since needs a commit}")
else
    targets=(--files "$(IFS=,; printf '%s' "$*")")
fi
CODE_SLOP_ROOT=$repo exec sh "$(dirname "$0")/../../hooks/code-slop.sh" mutation --tool shell-sampler --run \
    --root "$repo" --workers "$workers" --tests "$tests" "${targets[@]}" "$out/results.tsv"
