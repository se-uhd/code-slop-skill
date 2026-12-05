#!/bin/sh
# Hook of Claude Code, Codex, and pi at the start of a turn, before and after a tool call, and at the end of a turn. It
# passes the event on stdin to `code-slop hook`, which records HEAD and the configuration of HEAD at the start of a
# turn. It checks a new commit, an edited file, the edited tests, or a text that a tool call is about to post. It exits
# with the code of the command: 2 with the violations for the agent, 1 when a check failed, and 0 otherwise. Where the
# turn requires review records, it passes the start, each message, and the end of each subagent, which the CLI records
# as the witness of a review (ADR 016 of code-slop). With
# --session, it runs the parts of a session instead, which are the briefs and reports of subagents and the replies, and
# only where the configuration of the turn switches one on. It skips the events that no check needs without starting the
# JVM. The runner code-slop.sh next to it finds Java and the jar that the mise configuration pins, also without mise on
# the PATH. When they are missing or stale, it exits 1 with a note, which the client shows. docs/design.md of code-slop
# describes the events.
event=$(cat)
runner=$(dirname "$0")/code-slop.sh

# Names the runner that the launcher needs and exits 1, as the runner does when the check cannot run.
missing() {
    printf 'code-slop: %s\n' "the runner $runner is missing, so the checks did not run. Run code-slop vendor." >&2
    exit 1
}
configs='code-slop.toml .code-slop.toml config/code-slop.toml .claude/code-slop/code-slop.toml'

# The record of the session of the event in the common Git directory $1, which the CLI writes at each prompt of the
# user. Its field checks lists the parts that the configuration of HEAD switched on at the start of the turn.
record() {
    id=$(printf '%s' "$event" | sed -n -E 's/.*"session_id" *: *"([^"\\]*)".*/\1/p' | head -n 1)
    name=$(printf '%s' "$id" | tr -c 'A-Za-z0-9_-' '_' | cut -c 1-80)
    printf '%s/code-slop/session-%s.json\n' "$1" "${name:-default}"
}

# Whether the configuration file of HEAD in the repository $1, the first of $configs that HEAD holds as the CLI reads
# it, passes the awk program $2. A link passes, since the CLI follows it. The launcher reads no configuration of the
# working tree, which the agent may have changed in the turn.
committed() {
    listed=$(git -C "$1" ls-tree --full-tree HEAD -- $configs 2>/dev/null) || return 1
    for config in $configs; do
        entry=$(printf '%s\n' "$listed" | grep -F "$(printf '\t')$config" | head -n 1)
        [ -n "$entry" ] || continue
        case $entry in 120000*) return 0 ;; esac
        git -C "$1" show "HEAD:$config" 2>/dev/null | awk "$2"
        return
    done
    return 1
}

# A key of the table [session] that is true, also as a dotted key or in an inline table, as the CLI reads it.
session='/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[[[:space:]]*"?session"?[[:space:]]*\][[:space:]]*(#.*)?$/) }
    table && /^[[:space:]]*"?(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?session"?[[:space:]]*\.[[:space:]]*"?(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?session"?[[:space:]]*=[[:space:]]*\{.*(briefs|reports|replies)"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    END { exit !on }'

# A table [review] with required = true, also as a dotted key or in an inline table, as the CLI reads it.
review='/^[[:space:]]*\[/ { table = ($0 ~ /^[[:space:]]*\[[[:space:]]*"?review"?[[:space:]]*\][[:space:]]*(#.*)?$/) }
    table && /^[[:space:]]*"?required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?review"?[[:space:]]*\.[[:space:]]*"?required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    /^[[:space:]]*"?review"?[[:space:]]*=[[:space:]]*\{.*required"?[[:space:]]*=[[:space:]]*true/ { on = 1 }
    END { exit !on }'

# Whether the turn records the subagents of a review. The record of the session lists the part review, which the CLI
# writes at each prompt from the configuration of HEAD. Without a record, HEAD decides.
witness() {
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    record=$(record "$common")
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"review"' "$record"
    else
        committed "$(dirname "$0")" "$review"
    fi
}

if [ "${1:-}" = --session ]; then
    # The plugin runs this launcher from its own directory, so the repository is the one of the project.
    paths=$(git -C "${CLAUDE_PROJECT_DIR:-.}" rev-parse --path-format=absolute --show-toplevel --git-common-dir \
        2>/dev/null) || exit 0
    root=$(printf '%s\n' "$paths" | sed -n 1p)
    printf '%s' "$event" | grep -E -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e '"tool_name" *: *"(Agent|SendMessage|SubagentHandback|steer_subagent|subagent)"' ||
        exit 0
    # The parts of the record hold for the turn. A prompt starts a turn, and without a record HEAD decides.
    record=$(record "$(printf '%s\n' "$paths" | sed -n 2p)")
    prompt=$(printf '%s' "$event" | grep -E '"hook_event_name" *: *"UserPromptSubmit"')
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"(briefs|reports|replies)"' "$record" ||
            { [ -n "$prompt" ] && committed "$root" "$session"; } ||
            exit 0
    else
        committed "$root" "$session" || exit 0
    fi
    [ -f "$runner" ] || missing
    printf '%s' "$event" | CODE_SLOP_ROOT=$root sh "$runner" hook --root "$root" --session
    exit
fi

# Whether the event edits a file without an extension whose first line starts with #!, as a script does. The CLI finds
# the language of such a file by the interpreter of its shebang. A relative path is relative to the cwd of the event.
script() {
    dir=$(printf '%s' "$event" | grep -o -E '"cwd" *: *"[^"\\]*"' | head -n 1 | sed -E 's/^"cwd" *: *"(.*)"$/\1/')
    printf '%s' "$event" |
        grep -o -E -e '"(file_path|path)" *: *"@?[^"\\]*"' -e '\*\*\* (Add File|Update File|Move to): [^"\\]*' |
        sed -E -e 's/^"(file_path|path)" *: *"@?(.*)"$/\2/' -e 's/^\*\*\* [A-Za-z ]+: //' |
        {
            while IFS= read -r path; do
                case ${path##*/} in *.* | '') continue ;; esac
                case $path in /*) ;; *) path=${dir:-.}/$path ;; esac
                [ "$(head -c 2 "$path" 2>/dev/null)" = '#!' ] && exit 0
            done
            exit 1
        }
}

# The events that a check needs: the start and the end of a turn, and a shell command that names git and commit. An edit
# counts for a file with an extension or a file name of a language adapter of code-slop, of Markdown, or of the baseline
# (tsv). The configuration code-slop.toml, which names the path of the baseline, has the extension of TOML. A file name
# matches at the end of the path, so a longer name, such as xDockerfile, passes too. A patch of Codex that deletes such
# a file counts too. An edit of a script without an extension counts as well. Before a tool call, a shell command counts
# when it names a tool or an option that posts a text (gh, glab, merge_request. or pushOption of git push, the API of
# GitHub or GitLab) or the verb of a post after any name, such as $GH pr comment. Another tool counts where the turn
# switches [[hook.post-tools]] on. The command is read without the quotes and backslashes of the shell and with a space
# for each tab and newline, so that "gh", g\h, and gh\<newline> count as gh. The name of a shell tool matches in any
# case, as the CLI reads it in lowercase. grep reads the fields of the event in linear time, and skips the content of a
# file in tool_response, because JSON escapes the quotes in it. LauncherTest checks the lists of extensions and file
# names against the language adapters, and PostFormsTest the forms of the posts.
extensions='md|tsv|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript|jq|awk|pl|pm|sed|service|socket|device|mount|automount|swap|target|path|timer|slice|scope|toml|yaml|yml|xml|plist|xsd|xsl|xslt|dockerfile|containerfile'
names='Dockerfile|Containerfile|shellcheckrc|newsyslog\.conf|newsyslog\.d/[^/"\\]*\.conf'
files='(\.('"$extensions"')|'"$names"')'
command='"command" *: *"([^"\\]|\\.)*'
if printf '%s' "$event" | grep -E -q '"hook_event_name" *: *"PreToolUse"'; then
    if printf '%s' "$event" | grep -E -i -q '"tool_name" *: *"(bash|powershell)"'; then
        plain=$(printf '%s' "$event" | sed -E -e 's/\\[\\"]//g' -e 's/\\[nrt]/ /g' -e "s/[\$]'//g" -e "s/'//g")
        start='"command" *: *"([^"]*[^"A-Za-z0-9_.-])?'
        printf '%s' "$plain" | grep -E -q \
            -e "$start"'(gh|glab)([^"A-Za-z0-9_-]|")' \
            -e '"command" *: *"[^"]*(merge_request\.|[Pp]ush[Oo]ption|api\.github\.com|/api/v[34]/|/api/graphql)' \
            -e '"command" *: *"[^"]*[[:space:]](pr|issue|mr)[[:space:]]+(create|edit|comment|review|close|reopen|update|note)' \
            -e '"command" *: *"[^"]*[[:space:]]api[[:space:]]' ||
            exit 0
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"(Agent|SendMessage|SubagentHandback)"'; then
        witness || exit 0
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"(steer_subagent|subagent)"'; then
        exit 0
    else
        # Another tool posts only as a tool of [[hook.post-tools]] in the configuration of the turn.
        common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || exit 0
        record=$(record "$common")
        if grep -q '"checks":' "$record" 2>/dev/null; then
            grep -q '"post-tools"' "$record" || exit 0
        else
            committed "$(dirname "$0")" '/post-tools/ { on = 1 } END { exit !on }' || exit 0
        fi
    fi
elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"Agent"'; then
    witness || exit 0
else
    printf '%s' "$event" | grep -E -i -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e "$command"'git([^"\\]|\\.)*commit' \
        -e '"(file_path|path)" *: *"([^"\\]|\\.)*'"$files"'"' \
        -e '\*\*\* (Add File|Update File|Delete File|Move to): ([^"\\]|\\[^n])*'"$files"'(\\n|")' ||
        script ||
        exit 0
fi

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0

[ -f "$runner" ] || missing
printf '%s' "$event" | sh "$runner" hook --root "$root"
