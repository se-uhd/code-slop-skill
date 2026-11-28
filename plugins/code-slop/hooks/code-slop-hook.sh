#!/bin/sh
# Hook of Claude Code, Codex, and pi at the start of a turn, after a tool call, and at the end of a turn. It passes the
# event on stdin to `code-slop hook`, which notes HEAD at the start of a turn and checks a new commit, an edited file,
# or the edited tests. It exits with the code of the command: 2 with the violations for the agent, 1 when a check
# failed, and 0 otherwise. It skips the events that no check needs without starting the JVM. The runner code-slop.sh
# next to it finds Java and the jar that mise.toml pins, also without mise on the PATH, and exits 0 with a note when
# they are missing or stale. docs/design.md of code-slop describes the events.
event=$(cat)

# The events that a check needs: the start and the end of a turn, and a shell command that names git and commit. An edit
# counts for a file with an extension of a language adapter of code-slop, of Markdown, or of the baseline (tsv), and for
# the configuration code-slop.toml, which names the path of the baseline. A patch of Codex that deletes such a file counts
# too. grep reads the fields of the event in linear time, and skips the content of a file in tool_response, because
# JSON escapes the quotes in it. LauncherTest checks the list of extensions against the language adapters.
extensions='md|tsv|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript'
files='(\.('"$extensions"')|code-slop\.toml)'
printf '%s' "$event" | grep -E -i -q \
    -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
    -e '"command" *: *"([^"\\]|\\.)*git([^"\\]|\\.)*commit' \
    -e '"(file_path|path)" *: *"([^"\\]|\\.)*'"$files"'"' \
    -e '\*\*\* (Add File|Update File|Delete File|Move to): ([^"\\]|\\[^n])*'"$files"'(\\n|")' ||
    exit 0

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0

runner=$(dirname "$0")/code-slop.sh
if [ ! -f "$runner" ]; then
    printf 'code-slop: %s\n' "the runner $runner is missing, so the checks did not run. Run code-slop vendor." >&2
    exit 0
fi
printf '%s' "$event" | sh "$runner" hook --root "$root"
