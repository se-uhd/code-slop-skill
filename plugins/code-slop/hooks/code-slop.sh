#!/bin/sh
# Runs a code-slop command, such as `check-commit --message-file <file>`, with Java 17 or later and the jar that the
# mise configuration of the repository pins, and exits with the exit code of the command. It looks for both in the mise
# data directory, so it works without mise on the PATH, as in the commit dialog of an IDE. The check cannot run when
# Java 17 or the jar is missing, the jar does not match the pinned checksum, or no tool can compute the checksum. The
# runner then prints a note with the cause and exits 1, so that the agent, the IDE, or Git shows it.
#
# The jar is the file or directory in CODE_SLOP_JAR, the jar of the pinned version in the mise data directory, or the
# jar that `mise where http:code-slop-cli` names in the repository. docs/consumers.md of code-slop describes the
# launchers.
here=$(cd "$(dirname "$0")" && pwd) || exit 1
# CODE_SLOP_ROOT names the repository when the runner is outside it, as in the plugin directory. Git sets GIT_DIR for a
# hook in a linked worktree, and with GIT_DIR set, `git -C` takes the runner directory as the root. The runner
# therefore unsets GIT_DIR and GIT_WORK_TREE of its caller before it looks for the root.
root=${CODE_SLOP_ROOT:-}
[ -n "$root" ] || root=$(
    unset GIT_DIR GIT_WORK_TREE
    git -C "$here" rev-parse --show-toplevel 2>/dev/null
) || root=$(cd "$here/../.." && pwd)

note() {
    printf 'code-slop: %s\n' "$1" >&2
    exit 1
}

# External: https://mise.jdx.dev/configuration.html the configuration files that mise reads in a directory, which the
# runner checks in this order
configs='mise.toml .mise.toml mise/config.toml .mise/config.toml .config/mise.toml .config/mise/config.toml'

# Prints key $2 (version or checksum) of tool $1 from the first mise configuration in the root that pins the tool. A pin
# has the form `tool = 'v'`, `"tool" = { version = "v", ... }`, or a table `[tools."tool"]` with one key per line. The
# function strips the prefix sha256: from a checksum.
pin() {
    for config in $configs; do
        [ -f "$root/$config" ] || continue
        value=$(awk -v tool="$1" -v key="$2" -v q="'" '
            BEGIN { quote = "[\"" q "]"; quoted = quote "[^\"" q "]*" quote }
            function unquote(text) { return match(text, quoted) ? substr(text, RSTART + 1, RLENGTH - 2) : "" }
            function field(text) {
                if (!match(text, "(^|[{,[:space:]])" key "[[:space:]]*=[[:space:]]*" quoted)) return ""
                text = substr(text, RSTART, RLENGTH)
                return unquote(substr(text, index(text, "=") + 1))
            }
            function emit(text) { sub("^sha256:", "", text); if (text != "") { print text; exit } }
            /^[[:space:]]*\[/ {
                header = $0; sub("#.*", "", header); gsub("[[:space:]\"" q "]", "", header)
                tools = header == "[tools]"; table = header == "[tools." tool "]"; next
            }
            table { emit(field($0)); next }
            tools && index($0, "=") {
                name = substr($0, 1, index($0, "=") - 1); gsub("[[:space:]\"" q "]", "", name)
                if (name != tool) next
                rest = substr($0, index($0, "=") + 1)
                if (rest ~ /^[[:space:]]*\{/) emit(field(rest)); else if (key == "version") emit(unquote(rest))
            }' "$root/$config")
        if [ -n "$value" ]; then
            printf '%s\n' "$value"
            return 0
        fi
    done
}

# External: https://mise.jdx.dev/directories.html the mise data directories, which hold the installed tools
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

version=$(pin http:code-slop-cli version)
jar=${CODE_SLOP_JAR:-}
pinned=
if [ -z "$jar" ]; then
    pinned=yes
    [ -n "$version" ] && jar=$(installed "http-code-slop-cli/$version")
    if [ -z "$jar" ] && command -v mise >/dev/null 2>&1; then
        jar=$(cd "$root" && mise where http:code-slop-cli 2>/dev/null)
    fi
fi
# Prints the last code-slop-cli jar in folder $1 in name order, or nothing.
pick() {
    picked=
    for candidate in "$1"/code-slop-cli*.jar; do
        [ -f "$candidate" ] && picked=$candidate
    done
    printf '%s\n' "$picked"
}

# A run of the CLI opens its jar again by path to read service lists and catalogs, and a build can replace the jar in a
# CODE_SLOP_JAR folder. The runner therefore gives the picked jar a hard link of its own, which a later install leaves
# on the old jar. When an install deletes the picked jar before the link exists, the runner picks again. When it cannot
# create the link, it runs the jar by its path. At exit, also on a signal, it removes its temporary file and its link.
# It also removes the links of earlier runs that have ended.
errors=
link=
run=
trap 'rm -f ${errors:+"$errors"} ${link:+"$link"}' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
if [ -d "$jar" ] && [ -n "${CODE_SLOP_JAR:-}" ]; then
    folder=$jar
    for stale in "$folder"/.code-slop-run-*.jar; do
        pid=${stale##*-run-}
        [ -f "$stale" ] && ! kill -0 "${pid%.jar}" 2>/dev/null && rm -f "$stale"
    done
    link=$folder/.code-slop-run-$$.jar
    tries=0
    while [ "$tries" -lt 20 ]; do
        picked=$(pick "$folder")
        [ -n "$picked" ] || break
        jar=$picked
        [ -w "$folder" ] || break
        ln -f "$jar" "$link" 2>/dev/null && run=$link && break
        tries=$((tries + 1))
    done
elif [ -d "$jar" ]; then
    picked=$(pick "$jar")
    jar=${picked:-$jar}
fi
# The value of CODE_SLOP_JAR counts as a folder when it is a directory, or when it is not a file and does not end in
# .jar, as cli/build/libs before the first build. For a folder, the note holds only the advice to put a jar there,
# because a launcher can replace the value of the user with the folder, as in a code-slop checkout.
if [ ! -f "$jar" ] && [ -z "$run" ]; then
    if [ -n "${CODE_SLOP_JAR:-}" ]; then
        if [ -d "$CODE_SLOP_JAR" ] || [ "${CODE_SLOP_JAR%.jar}" = "$CODE_SLOP_JAR" ]; then
            note "CODE_SLOP_JAR is $CODE_SLOP_JAR, which holds no jar of code-slop, so the check did not run. Put a \
code-slop-cli jar there."
        fi
        note "CODE_SLOP_JAR is $CODE_SLOP_JAR, which is not a jar of code-slop, so the check did not run. Point \
CODE_SLOP_JAR to a code-slop-cli jar."
    elif [ -n "$version" ]; then
        note "the jar of code-slop $version is not installed, so the check did not run. Run mise install."
    else
        note "no mise configuration of $root pins http:code-slop-cli, so the check did not run. Pin it, or set \
CODE_SLOP_JAR to the jar."
    fi
fi

# mise verifies the checksum only when it installs a version, so a jar that stayed after the pin changed is stale.
expected=$(pin http:code-slop-cli checksum)
if [ -n "$pinned" ] && [ -n "$expected" ]; then
    actual=$(sha256 "$jar")
    [ -n "$actual" ] || note "neither sha256sum nor shasum can compute the checksum of $jar, so the check did not run. \
Install one of them."
    if [ "$actual" != "$expected" ]; then
        note "$jar does not match the checksum of the pin, so the check did not run. Reinstall it with \
mise uninstall http:code-slop-cli@$version && mise install."
    fi
fi

# Prints the major version of the java executable $1, read from the release file in its Java home. It prints nothing
# when the home has no release file, as for a launcher such as /usr/bin/java on macOS. Java 8 writes its version as
# 1.8.0.
major() {
    release=$(dirname "$(dirname "$1")")/release
    [ -f "$release" ] || return 0
    sed -n -E 's/^JAVA_VERSION="(1\.)?([0-9]+).*/\2/p' "$release" | head -n 1
}

# Picks Java in this order: the Java that mise pins for the repository, from the mise data directory or from
# `mise which java`, then JAVA_HOME, then the PATH. The pin comes first, so that an older Java in JAVA_HOME or on the
# PATH of an IDE does not take precedence. The jar needs Java 17, so the runner skips a Java with an older version in
# its release file. A Java without a release file that turns out older gets a similar note.
java=
older=
for source in pin mise home path; do
    case $source in
        pin) java_version=$(pin java version) && candidate=${java_version:+$(installed "java/$java_version/bin/java")} ;;
        mise) candidate=$(command -v mise >/dev/null 2>&1 && cd "$root" && mise which java 2>/dev/null) ;;
        home) candidate=${JAVA_HOME:+$JAVA_HOME/bin/java} ;;
        path) candidate=$(command -v java 2>/dev/null) ;;
    esac
    [ -n "$candidate" ] && [ -x "$candidate" ] || continue
    found=$(major "$candidate")
    if [ -n "$found" ] && [ "$found" -lt 17 ]; then
        older="${older:+$older, }$candidate (Java $found)"
        continue
    fi
    java=$candidate
    break
done
if [ -z "$java" ]; then
    note "no Java 17 or later was found${older:+, only $older}, so the check did not run. Install Java 17 or later, \
or set JAVA_HOME to it."
fi

errors=$(mktemp) || note "a temporary file cannot be created, so the check did not run."
run=${run:-$jar}
"$java" -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xshare:auto -jar "$run" "$@" 2>"$errors"
code=$?
if [ "$code" -ne 0 ] && grep -q UnsupportedClassVersionError "$errors"; then
    rm -f "$errors"
    note "$java is older than Java 17, which the jar of code-slop needs, so the check did not run. Install Java 17 \
or later, or set JAVA_HOME to it."
fi
cat "$errors" >&2
rm -f "$errors"
exit "$code"
