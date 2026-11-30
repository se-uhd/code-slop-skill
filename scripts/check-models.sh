#!/bin/sh
# Checks the TLA+ models of this repository with TLC, once for each of their configurations, which set stop-blocks to 0,
# 1, and 3. The models are cli/src/test/tla/StopHook.tla, the protocol of the Stop hook (ADR 003), and TextGuard.tla,
# the refusals of the hook before a tool call that posts a text or hands one to another agent. TLC is the jar of the
# tool http:tla2tools of mise.toml, or the file in TLA2TOOLS. The states go to a temporary directory. Exit code 0 means
# that every invariant and property holds.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
# Without mise on the PATH, such as in a Gradle daemon that an IDE starts, the jar is in the install directory of mise.
version=$(sed -n 's/^"http:tla2tools" = { version = "\([^"]*\)".*/\1/p' "$root/mise.toml")
jar=${TLA2TOOLS:-}
if [ -z "$jar" ] && command -v mise >/dev/null 2>&1; then
    dir=$(cd "$root" && mise where http:tla2tools 2>/dev/null) || dir=
    [ -z "$dir" ] || jar=$dir/tla2tools.jar
fi
[ -f "$jar" ] || jar=${MISE_DATA_DIR:-$HOME/.local/share/mise}/installs/http-tla2tools/$version/tla2tools.jar
[ -f "$jar" ] || {
    echo "Cannot find tla2tools.jar. Run mise install, or set TLA2TOOLS to its path." >&2
    exit 1
}
java=java
[ -n "${JAVA_HOME:-}" ] && java=$JAVA_HOME/bin/java
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp "$root"/cli/src/test/tla/*.tla "$root"/cli/src/test/tla/*.cfg "$work"/
cd "$work"
for model in StopHook TextGuard; do
    for config in "$model".cfg "$model"-*.cfg; do
        echo "$config:"
        "$java" -XX:+UseParallelGC -cp "$jar" tlc2.TLC -config "$config" -workers auto -cleanup -metadir "$work/states" \
            "$model.tla" >"$work/tlc.log" 2>&1 || {
            cat "$work/tlc.log" >&2
            exit 1
        }
        grep -E 'Model checking completed|distinct states found' "$work/tlc.log"
    done
done
