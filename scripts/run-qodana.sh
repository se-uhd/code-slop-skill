#!/bin/sh
# Runs the Qodana scan of .github/workflows/run-qodana.yml locally, with the linter, profile, and fail threshold from
# qodana.yaml, on a copy of the files that Git tracks. It fails where the CI job fails, and it needs Docker.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
linter=$(sed -n 's/^linter: *//p' "$root/qodana.yaml")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git -C "$root" ls-files -z | (cd "$root" && xargs -0 tar -cf -) | tar -xf - -C "$work"
docker run --rm -v "$work":/data/project -v "$work/.qodana-results":/data/results "$linter" --fail-threshold 0
