#!/bin/sh
# Runs markdownlint-cli2 on the Markdown files of the repository with the rules in .markdownlint-cli2.yaml, and Vale
# with the word limits that .vale.ini turns on. The version and the integrity hashes of markdownlint-cli2 and of each
# package that it needs are in config/markdownlint/package-lock.json, which npm ci installs into
# config/markdownlint/node_modules. Node and Vale are the versions that mise.toml pins: the script runs npm,
# markdownlint-cli2, and Vale through mise exec when mise is on the PATH, also in a Gradle daemon that an IDE starts.
# Vale reads the Markdown files that Git tracks or would track, except the test data of the checks. It reads only the
# files that exist, because Vale fails on a missing file, and Git lists a deleted or renamed file until the change is
# staged. Exit code 0 means that no Markdown file breaks a rule.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
dir=$root/config/markdownlint
run() {
    if command -v mise >/dev/null 2>&1; then (cd "$root" && mise exec -- "$@"); else "$@"; fi
}
# The copy of the lock file in node_modules shows that npm ci installed this lock file, so a later run skips npm ci.
if ! cmp -s "$dir/package-lock.json" "$dir/node_modules/.installed-lock.json" 2>/dev/null; then
    run npm ci --prefix "$dir" --ignore-scripts --no-audit --no-fund --silent
    cp "$dir/package-lock.json" "$dir/node_modules/.installed-lock.json"
fi
cd "$root"
run "$dir/node_modules/.bin/markdownlint-cli2"
git ls-files -z --cached --others --exclude-standard -- '*.md' ':(exclude)cli/src/test/resources/**' |
    xargs -0 sh -c 'for f do if [ -f "$f" ]; then printf "%s\0" "$f"; fi; done' sh |
    run xargs -0 vale --output=line
