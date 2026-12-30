#!/bin/sh
# Runs a code-slop command, such as `scan-commit-tests HEAD`, with Java 25 or later and the jar that the
# mise configuration of the repository pins, and exits with the exit code of the command. It looks for both in the mise
# data directory, so it works without mise on the PATH, as in the commit dialog of an IDE. The check cannot run without
# Java 25 or the jar, or when the jar does not match the pinned checksum. It also cannot run when no tool can compute
# the checksum. The wrapper script then prints a note with the cause and exits 2 (ADR 017 of code-slop). A hook
# distinguishes this exit code of a command that could not run from the exit code 1 of a finding.
#
# The jar is the file or directory in CODE_SLOP_JAR, the jar of the pinned version in the mise data directory, or the
# jar that `mise where http:code-slop-cli` names in the repository. docs/consumers/agent-clients.md of code-slop
# describes the wrapper script.
here=$(cd "$(dirname "$0")" && pwd -P) || exit 2
# CODE_SLOP_ROOT names the repository when the wrapper script is outside it, as in the plugin directory. Otherwise, the
# root is the nearest folder above the wrapper script with a .git, which is a file in a linked worktree. The wrapper
# script does not run Git, because Git fails where mise provides it and the repository has an untrusted mise file.
root=${CODE_SLOP_ROOT:-$here}
while [ -z "${CODE_SLOP_ROOT:-}" ] && [ ! -e "$root/.git" ]; do
    [ "$root" != / ] || { root=$(cd "$here/../.." && pwd) && break; }
    root=$(dirname "$root")
done

note() {
    printf 'code-slop: %s\n' "$1" >&2
    exit 2
}

# External: https://mise.jdx.dev/configuration.html the configuration files that mise reads in a directory, which the
# wrapper script checks in this order
configs='mise.toml .mise.toml mise/config.toml .mise/config.toml .config/mise.toml .config/mise/config.toml'
# ADR-037 the mise file that mise reads only in its own folder. mise runs there, where it also reads the root.
configs="$configs .config/code-slop/mise.toml"
mise_folder=$root
[ ! -f "$root/.config/code-slop/mise.toml" ] || mise_folder=$root/.config/code-slop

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

# External: https://mise.jdx.dev/directories.html the mise data directories, which hold the installed tools. A version
# with .. could name a program of the repository outside them, and mise refuses such a version too.
installed() {
    case $1 in *..*) return 0 ;; esac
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
        jar=$(cd "$mise_folder" && mise where http:code-slop-cli 2>/dev/null)
    fi
fi
# Whether the version $1 $2 $3 (year, month, and revision) is not older than the version $4 $5 $6.
later() {
    [ "$1" -gt "$4" ] || { [ "$1" -eq "$4" ] && { [ "$2" -gt "$5" ] || { [ "$2" -eq "$5" ] && [ "$3" -ge "$6" ]; }; }; }
}

# Prints the code-slop-cli jar of the highest version in folder $1, or nothing. A version has the form YYYY-0M or
# YYYY-0M_revN of docs/release.md, so that 2026-12_rev10 comes after 2026-12_rev9. A jar without such a version comes
# before the others, and of two jars of the same version the last in name order wins.
pick() {
    picked= year=0 month=0 revision=0
    for candidate in "$1"/code-slop-cli*.jar; do
        [ -f "$candidate" ] || continue
        version=${candidate##*/code-slop-cli-}
        version=${version%.jar}
        y=${version%%-*} m=${version#*-} r=0
        case $m in *_rev*) r=${m#*_rev} m=${m%%_rev*} ;; esac
        case "$y.$m.$r" in *[!0-9.]* | .* | *..* | *.) y=0 m=0 r=0 ;; esac
        if [ -z "$picked" ] || later "$y" "$m" "$r" "$year" "$month" "$revision"; then
            picked=$candidate year=$y month=$m revision=$r
        fi
    done
    printf '%s\n' "$picked"
}

# A run of the CLI opens its jar again by path to read service lists and rule sets, and a build can replace the jar in a
# CODE_SLOP_JAR folder. The wrapper script therefore gives the picked jar a hard link of its own, which a later install
# leaves on the old jar. When an install deletes the picked jar before the link exists, the wrapper script picks again.
# When it cannot create the link, it runs the jar by its path. At exit, also on a signal, it removes its temporary
# file and its link. It also removes the links of earlier runs that have ended.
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
    # A build can replace the newest jar between the pick and the link, so the loop picks again until the link
    # succeeds or the same jar fails twice.
    previous=
    while :; do
        picked=$(pick "$folder")
        [ -n "$picked" ] || break
        jar=$picked
        [ -w "$folder" ] || break
        ln -f "$jar" "$link" 2>/dev/null && run=$link && break
        [ "$picked" != "$previous" ] || break
        previous=$picked
    done
elif [ -d "$jar" ]; then
    picked=$(pick "$jar")
    jar=${picked:-$jar}
fi
# The value of CODE_SLOP_JAR counts as a folder when it is a directory, or when it is not a file and does not end in
# .jar, as cli/build/libs before the first build. For a folder, the note holds only the advice to put a jar there,
# because a hook can replace the value of the user with the folder, as in a code-slop checkout.
if [ ! -f "$jar" ] && [ -z "$run" ]; then
    if [ -n "${CODE_SLOP_JAR:-}" ]; then
        if [ -d "$CODE_SLOP_JAR" ] || [ "${CODE_SLOP_JAR%.jar}" = "$CODE_SLOP_JAR" ]; then
            note "the check did not run, because CODE_SLOP_JAR is $CODE_SLOP_JAR, which holds no jar of code-slop. \
Put a code-slop-cli jar there."
        fi
        note "the check did not run, because CODE_SLOP_JAR is $CODE_SLOP_JAR, which is not a jar of code-slop. Point \
CODE_SLOP_JAR to a code-slop-cli jar."
    elif [ -n "$version" ]; then
        note "the check did not run, because the jar of code-slop $version is not installed. Run mise install in \
$mise_folder."
    else
        note "the check did not run, because no mise configuration of $root pins http:code-slop-cli. Pin it, or set \
CODE_SLOP_JAR to the jar."
    fi
fi

# mise verifies the checksum only when it installs a version, so a jar that stayed after the pin changed is stale.
expected=$(pin http:code-slop-cli checksum)
if [ -n "$pinned" ] && [ -n "$expected" ]; then
    actual=$(sha256 "$jar")
    [ -n "$actual" ] || note "the check did not run, because neither sha256sum nor shasum can compute the checksum of \
$jar. Install one of them."
    if [ "$actual" != "$expected" ]; then
        note "the check did not run, because $jar does not match the checksum of the pin. Reinstall it in $mise_folder \
with mise uninstall http:code-slop-cli@$version && mise install."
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
# PATH of an IDE does not take precedence. The jar needs Java 25, so the wrapper script skips a Java with an older
# version in its release file. A Java without a release file that turns out older gets a similar note.
java=
older=
for source in pin mise home path; do
    case $source in
        pin) java_version=$(pin java version) && candidate=${java_version:+$(installed "java/$java_version/bin/java")} ;;
        mise) candidate=$(command -v mise >/dev/null 2>&1 && cd "$mise_folder" && mise which java 2>/dev/null) ;;
        home) candidate=${JAVA_HOME:+$JAVA_HOME/bin/java} ;;
        path) candidate=$(command -v java 2>/dev/null) ;;
    esac
    [ -n "$candidate" ] && [ -x "$candidate" ] || continue
    found=$(major "$candidate")
    if [ -n "$found" ] && [ "$found" -lt 25 ]; then
        older="${older:+$older, }$candidate (Java $found)"
        continue
    fi
    java=$candidate
    break
done
if [ -z "$java" ]; then
    note "the check did not run, because no Java 25 or later was found${older:+, only $older}. Install Java 25 or \
later, or set JAVA_HOME to it."
fi

errors=$(mktemp) || note "the check did not run, because a temporary file cannot be created."
run=${run:-$jar}
"$java" -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xshare:auto -jar "$run" "$@" 2>"$errors"
code=$?
if [ "$code" -ne 0 ] && grep -q UnsupportedClassVersionError "$errors"; then
    rm -f "$errors"
    note "the check did not run, because $java is older than Java 25, which the jar of code-slop needs. Install Java \
25 or later, or set JAVA_HOME to it."
fi
cat "$errors" >&2
rm -f "$errors"
exit "$code"
