#!/bin/sh
# Hook of Claude Code, Codex, and pi at the start of a turn, before and after a tool call, and at the end of a turn. It
# passes the event on stdin to `code-slop hook`, which notes HEAD at the start of a turn. It checks a new commit, an
# edited file, the edited tests, or a text that a tool call is about to post. It exits with the code of the command: 2
# with the violations for the agent, 1 when a check failed, and 0 otherwise. With --session, it runs the parts of a
# session instead, which are the briefs and reports of subagents and the replies, and only in a repository that switches
# one on in its code-slop.toml. It skips the events that no check needs without starting the JVM. The runner
# code-slop.sh next to it finds Java and the jar that mise.toml pins, also without mise on the PATH, and exits 0 with a
# note when they are missing or stale. docs/design.md of code-slop describes the events.
event=$(cat)
runner=$(dirname "$0")/code-slop.sh

if [ "${1:-}" = --session ]; then
    # The plugin runs this launcher from its own directory, so the repository is the one of the project.
    root=$(git -C "${CLAUDE_PROJECT_DIR:-.}" rev-parse --show-toplevel 2>/dev/null) || exit 0
    printf '%s' "$event" | grep -E -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e '"tool_name" *: *"(Agent|SendMessage|SubagentHandback|steer_subagent|subagent)"' ||
        exit 0
    # A key of the table [session] that is true, in the first configuration file that exists, as the CLI reads it.
    switched=
    for config in code-slop.toml .code-slop.toml config/code-slop.toml .claude/code-slop/code-slop.toml; do
        [ -f "$root/$config" ] || continue
        awk '/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[session\][[:space:]]*(#.*)?$/) }
            table && /^[[:space:]]*(briefs|reports|replies)[[:space:]]*=[[:space:]]*true/ { on = 1 }
            END { exit !on }' "$root/$config" && switched=yes
        break
    done
    [ -n "$switched" ] || exit 0
    [ -f "$runner" ] || exit 0
    printf '%s' "$event" | CODE_SLOP_ROOT=$root sh "$runner" hook --root "$root" --session
    exit
fi

# The events that a check needs: the start and the end of a turn, and a shell command that names git and commit. An edit
# counts for a file with an extension of a language adapter of code-slop, of Markdown, or of the baseline (tsv), and for
# the configuration code-slop.toml, which names the path of the baseline. A patch of Codex that deletes such a file
# counts too. Before a tool call, only a command that posts a text, with gh, glab, or git push, or a tool of an MCP
# server counts. grep reads the fields of the event in linear time, and skips the content of a file in tool_response,
# because JSON escapes the quotes in it. LauncherTest checks the list of extensions against the language adapters.
extensions='md|tsv|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript'
files='(\.('"$extensions"')|code-slop\.toml)'
command='"command" *: *"([^"\\]|\\.)*'
if printf '%s' "$event" | grep -E -q '"hook_event_name" *: *"PreToolUse"'; then
    printf '%s' "$event" | grep -E -q \
        -e "$command"'(gh|glab)[[:space:]]+(pr|issue|mr)[[:space:]]' \
        -e "$command"'git[[:space:]]([^"\\]|\\.)*push' \
        -e '"tool_name" *: *"mcp__' ||
        exit 0
else
    printf '%s' "$event" | grep -E -i -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e "$command"'git([^"\\]|\\.)*commit' \
        -e '"(file_path|path)" *: *"([^"\\]|\\.)*'"$files"'"' \
        -e '\*\*\* (Add File|Update File|Delete File|Move to): ([^"\\]|\\[^n])*'"$files"'(\\n|")' ||
        exit 0
fi

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0

if [ ! -f "$runner" ]; then
    printf 'code-slop: %s\n' "the runner $runner is missing, so the checks did not run. Run code-slop vendor." >&2
    exit 0
fi
printf '%s' "$event" | sh "$runner" hook --root "$root"
