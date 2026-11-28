#!/bin/sh
# Runs a command of code-slop, such as `check-commit --message-file <file>`, with the Java and the jar that mise.toml of
# the repository pins, and exits with the code of the command. It finds both without mise on the PATH, as in the commit
# dialog of an IDE, in the data directory of mise. When Java or the jar is missing, or the installed jar does not match
# the checksum in mise.toml, it prints a note and exits 0, because CI runs the same check. It does the same when neither
# sha256sum nor shasum computes the checksum. With CI set, it exits 1.
#
# The jar is the file or the directory in CODE_SLOP_JAR, the jar of the pinned version in the data directory of mise, or
# the jar of `mise where http:code-slop-cli` in the repository. docs/consumers.md of code-slop describes the launchers.
here=$(cd "$(dirname "$0")" && pwd) || exit 1
# CODE_SLOP_ROOT names the repository when the runner is not inside of it, as in the directory of the plugin.
root=${CODE_SLOP_ROOT:-}
[ -n "$root" ] || root=$(git -C "$here" rev-parse --show-toplevel 2>/dev/null) || root=$(cd "$here/../.." && pwd)

note() {
    printf 'code-slop: %s\n' "$1" >&2
    [ -n "${CI:-}" ] && exit 1
    exit 0
}

# The version (or the checksum) of the tool $1 in mise.toml, as `tool = 'v'` or `"tool" = { version = "v", ... }`.
q="[\"']"
w='[[:space:]]*'
pin() {
    sed -n -E "s/^$w$q?$1$q?$w=$w(\{.*version$w=$w)?$q([^\"']+)$q.*/\2/p" "$root/mise.toml" 2>/dev/null | head -n 1
}
pinned_checksum() {
    sed -n -E "s/^$w$q?$1$q?$w=.*checksum$w=$w${q}sha256:([0-9a-f]+)$q.*/\1/p" "$root/mise.toml" 2>/dev/null | head -n 1
}

# External: https://mise.jdx.dev/directories.html The data directories of mise, which hold the installed tools.
installed() {
    for dir in ${MISE_DATA_DIR:-} ${XDG_DATA_HOME:+"$XDG_DATA_HOME/mise"} ${LOCALAPPDATA:+"$LOCALAPPDATA/mise"} \
        "${HOME:-/nonexistent}/.local/share/mise"; do
        if [ -e "$dir/installs/$1" ]; then
            printf '%s\n' "$dir/installs/$1"
            return 0
        fi
    done
    return 0
}

sha256() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | cut -d ' ' -f 1
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | cut -d ' ' -f 1
    fi
}

version=$(pin http:code-slop-cli)
jar=${CODE_SLOP_JAR:-}
pinned=
if [ -z "$jar" ]; then
    pinned=yes
    [ -n "$version" ] && jar=$(installed "http-code-slop-cli/$version")
    if [ -z "$jar" ] && command -v mise >/dev/null 2>&1; then
        jar=$(cd "$root" && mise where http:code-slop-cli 2>/dev/null)
    fi
fi
if [ -d "$jar" ]; then
    for candidate in "$jar"/code-slop-cli*.jar; do
        [ -f "$candidate" ] && jar=$candidate
    done
fi
[ -f "$jar" ] || note "the jar of code-slop is missing, so the check did not run. Run mise install."

# mise checks the checksum only when it installs a version, so a jar that stayed after the pin changed is stale.
expected=$(pinned_checksum http:code-slop-cli)
if [ -n "$pinned" ] && [ -n "$expected" ]; then
    actual=$(sha256 "$jar")
    [ -n "$actual" ] || note "neither sha256sum nor shasum can compute the checksum of $jar, so the check did not run. \
Install one of them."
    if [ "$actual" != "$expected" ]; then
        note "$jar does not match the checksum in mise.toml, so the check did not run. Reinstall it with \
mise uninstall http:code-slop-cli@$version && mise install."
    fi
fi

# Java: the one that mise pins for the repository, so that an older Java in JAVA_HOME or on the PATH of an IDE does not
# take precedence, then JAVA_HOME, then the PATH. The jar needs Java 25, and with an older Java it prints a note instead
# of an error.
java=
java_version=$(pin java)
[ -n "$java_version" ] && java=$(installed "java/$java_version/bin/java")
if [ -z "$java" ] && command -v mise >/dev/null 2>&1; then
    java=$(cd "$root" && mise which java 2>/dev/null) || java=
fi
if [ -z "$java" ]; then
    if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
        java=$JAVA_HOME/bin/java
    elif command -v java >/dev/null 2>&1; then
        java=java
    else
        note "Java is missing, so the check did not run. Run mise install."
    fi
fi

errors=$(mktemp) || note "a temporary file cannot be created, so the check did not run."
"$java" -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xshare:auto -jar "$jar" "$@" 2>"$errors"
code=$?
if [ "$code" -ne 0 ] && grep -q UnsupportedClassVersionError "$errors"; then
    rm -f "$errors"
    note "$java is older than Java 25, so the check did not run. Run mise install."
fi
cat "$errors" >&2
rm -f "$errors"
exit "$code"
