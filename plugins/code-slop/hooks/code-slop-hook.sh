#!/bin/sh
# Hook of Claude Code, Codex, and pi at the start of a turn, after a tool call, and at the end of a turn. It passes the
# event on stdin to `code-slop hook`, which notes HEAD at the start of a turn and checks a new commit, an edited file,
# or the edited tests, and exits with its code: 2 with the violations for the agent, 1 when a check failed, and 0
# otherwise. It skips the events that no check needs without starting the JVM, and exits 0 with a note when it finds no
# Java or no jar of code-slop.
#
# The jar is the file or the directory in CODE_SLOP_JAR, or the jar that mise installs for the tool
# http:code-slop-cli of the repository. docs/design.md of code-slop describes the events.
event=$(cat)

# The events that a check needs: the start and the end of a turn, a shell command that names git and commit, and an
# edit of a file with an extension of a language adapter of code-slop or of Markdown. grep reads the fields of the event
# in linear time, and skips the content of a file in tool_response, whose quotes JSON escapes. LauncherTest checks the
# list of extensions against the language adapters.
extensions='md|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript'
printf '%s' "$event" | grep -E -i -q \
    -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
    -e '"command" *: *"([^"\\]|\\.)*git([^"\\]|\\.)*commit' \
    -e '"(file_path|path)" *: *"([^"\\]|\\.)*\.('"$extensions"')"' \
    -e '\*\*\* (Add File|Update File|Move to): ([^"\\]|\\[^n])*\.('"$extensions"')(\\n|")' ||
    exit 0

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0

note() {
    printf 'code-slop: %s\n' "$1" >&2
    exit 0
}

jar=${CODE_SLOP_JAR:-}
if [ -z "$jar" ] && command -v mise >/dev/null 2>&1; then
    jar=$(cd "$root" && mise where http:code-slop-cli 2>/dev/null)
fi
if [ -d "$jar" ]; then
    for candidate in "$jar"/code-slop-cli*.jar; do
        [ -f "$candidate" ] && jar=$candidate
    done
fi
[ -f "$jar" ] || note "the jar of code-slop is missing, so the checks did not run. Run mise install."

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    java=$JAVA_HOME/bin/java
elif command -v java >/dev/null 2>&1; then
    java=java
elif command -v mise >/dev/null 2>&1; then
    java=$(cd "$root" && mise which java 2>/dev/null) || note "Java is missing. Run mise install."
else
    note "Java is missing, so the checks did not run."
fi

printf '%s' "$event" | "$java" -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xshare:auto -jar "$jar" hook --root "$root"
