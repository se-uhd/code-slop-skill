#!/bin/sh
# Runs markdownlint-cli2 on the Markdown files of the repository with the rules in .markdownlint-cli2.yaml, and Vale
# with the word limits that .vale.ini turns on. The version and the integrity hashes of markdownlint-cli2 and of each
# package that it needs are in config/markdownlint/package-lock.json, which npm ci installs into
# config/markdownlint/node_modules. Node and Vale are the versions that mise.toml pins: the script runs npm,
# markdownlint-cli2, and Vale through mise exec when mise is on the PATH, also in a Gradle daemon that an IDE starts.
# Both tools read the Markdown files that Git tracks or would track, except the test data of the checks, so that
# neither reads .git or a folder that only .git/info/exclude or a global excludes file ignores. markdownlint-cli2
# also leaves out the folders that the ignores of its configuration name. Both read only the files that exist,
# because Vale fails on a missing file, and Git lists a deleted or renamed file until the change is staged. Exit code 0
# means that no Markdown file breaks a rule. The script stops when Git cannot list the files.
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
# git ls-files writes its list in a command of its own, so that set -e ends the script when Git fails.
list=$(mktemp)
trap 'rm -f "$list"' EXIT
git ls-files -z --cached --others --exclude-standard -- '*.md' ':(exclude)cli/src/test/resources/**' >"$list"
# Each file of the list that exists, with the prefix $1 and a NUL byte after it.
existing() {
    xargs -0 sh -c 'prefix=$1; shift; for f do if [ -f "$f" ]; then printf "%s%s\0" "$prefix" "$f"; fi; done' \
        sh "$1" <"$list"
}
# With --no-globs, markdownlint-cli2 skips the globs of its configuration, and the prefix : marks a literal path.
existing : | run xargs -0 "$dir/node_modules/.bin/markdownlint-cli2" --no-globs
existing '' | run xargs -0 vale --output=line
