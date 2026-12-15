#!/bin/sh
# Hook launcher for Claude Code, Codex, and pi, which run it at the start and the end of a turn and before and after a
# tool call. It pipes the event to `code-slop hook`. At the start of a turn, that command records HEAD and its
# configuration. It checks a new commit, an edited file, the edited tests, or a text that a tool call is about to post.
# The launcher exits with the code of that command: 2 with violations for the agent, 1 when a check failed, and 0
# otherwise. It also passes the start, each message, and the end of each subagent, which the CLI records as the witness
# of a review (ADR 016 of code-slop). With --session, it runs the session checks instead: briefs and reports of
# subagents, replies, and the rule no-deferred-work, each only where the configuration of the turn switches it on. An
# event that no check needs exits without starting the JVM. The runner code-slop.sh in the same directory finds Java
# and the jar that the mise configuration pins, also without mise on the PATH. When either is missing or stale, the
# runner exits 1 with a note on stderr. docs/design.md of code-slop describes the events.
#
# Before a shell command or an edit tool, the launcher calls `code-slop hook --guard` wherever the push guard of ADR 016
# can apply, which only the CLI decides at each prompt (see guarded). When the CLI exits with 0 or 2, the launcher
# passes on its answer and its exit code: a refusal, a question, or nothing when the call may run. When the runner is
# missing or exits with another code, as for a jar without the guard, no CLI decides. The launcher then exits 0 and asks
# the user about the call where the guard could apply (see possible). The reason of the question holds the last line of
# the note of the runner, which the launcher also passes on to stderr. Codex cannot ask, and neither can pi without a
# UI, so there the launcher refuses. Elsewhere the launcher handles the call as where the guard does not apply.
event=$(cat)
runner=$(dirname "$0")/code-slop.sh

# Reports the missing runner and exits 1, as the runner does when a check cannot run.
missing() {
    printf 'code-slop: %s\n' "the runner $runner is missing, so the checks did not run. Run code-slop vendor." >&2
    exit 1
}
configs='code-slop.toml .code-slop.toml config/code-slop.toml .claude/code-slop/code-slop.toml'
# The shell tools of Claude Code, Codex, and pi, whose command the CLI reads. The launcher compares the name of the tool
# in any case, as the CLI reads it in lowercase.
shells='bash|powershell|monitor'
# The edit tools of Claude Code, Codex, and pi, whose paths the guard checks.
edits='Edit|Write|MultiEdit|NotebookEdit|edit|write|apply_patch'

# Prints the path of the file of the session of the event with the extension $2, json by default, below the common Git
# directory $1. The name follows Session.name of the CLI: each character other than a letter, a digit, _, or - becomes
# _, the name has at most 80 characters, and a missing or empty session ID gives default. The CLI writes the session
# record, session-<id>.json, at each user prompt, and its field checks lists the checks that the configuration of HEAD
# switched on.
record() {
    id=$(printf '%s' "$event" | sed -n -E 's/.*"session_id" *: *"([^"\\]*)".*/\1/p' | head -n 1)
    name=$(printf '%s' "$id" | tr -c 'A-Za-z0-9_-' '_' | cut -c 1-80)
    printf '%s/code-slop/session-%s.%s\n' "$1" "${name:-default}" "${2:-json}"
}

# Whether commit $2 (HEAD by default) of repository $1 holds a code-slop configuration, the first file of $configs that
# the commit holds, as the CLI reads it. With $3, the file must also contain a match of the extended regular expression
# $3. A symbolic link always counts, since the CLI follows it. A file that Git lists but cannot read without a fetch,
# such as a blob that a partial clone lacks, counts too, as for the CLI. Git reads only the objects in the clone. The
# launcher reads no TOML, so that only the CLI reads the values of the configuration, and it never reads the
# configuration in the working tree, which the agent may have changed during the turn.
committed() {
    git -C "$1" rev-parse -q --verify "${2:-HEAD}^{commit}" >/dev/null 2>&1 || return 1
    listed=$(GIT_NO_LAZY_FETCH=1 git -C "$1" ls-tree --full-tree "${2:-HEAD}" -- $configs 2>/dev/null) || return 0
    for config in $configs; do
        entry=$(printf '%s\n' "$listed" | grep -F "$(printf '\t')$config" | head -n 1)
        [ -n "$entry" ] || continue
        case $entry in 120000*) return 0 ;; esac
        [ -n "${3:-}" ] || return 0
        text=$(GIT_NO_LAZY_FETCH=1 git -C "$1" show "${2:-HEAD}:$config" 2>/dev/null) || return 0
        printf '%s\n' "$text" | grep -E -q -e "$3"
        return
    done
    return 1
}

# Whether the turn records the subagents of a review. It does when the session record lists review, which the CLI takes
# from the configuration of HEAD at each prompt. Without a record, the CLI decides wherever HEAD holds a configuration.
witness() {
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    record=$(record "$common")
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"review"' "$record"
    else
        committed "$(dirname "$0")"
    fi
}

# Whether the push guard can apply (ADR 016 of code-slop), which only the CLI decides at each prompt. Where it does not
# apply to the turn, the CLI writes the file session-<id>.unguarded, and the launcher deletes the file at the next
# prompt before it runs the CLI.
guarded() {
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    [ ! -f "$(record "$common" unguarded)" ]
}

# Whether the push guard could apply, for a call that no CLI with the guard checked. It could where the session record
# lists the check review, or where the state file guard of the push watch exists. It also could where the configuration
# of HEAD is a symbolic link, Git cannot read it, or it contains the word review or a backslash, which can escape a
# character of a key. The test reads no TOML, so that only the CLI reads the configuration (ADR 016 of code-slop).
possible() {
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 0
    grep -E -q '"checks":\[[^]]*"review"' "$(record "$common")" 2>/dev/null && return 0
    [ -f "$common/code-slop/guard" ] && return 0
    committed "$(dirname "$0")" HEAD 'review|\\'
}

# Prints text $1 as the content of a JSON string: a backslash and a quote get a backslash before them, and a control
# character, such as a line feed, becomes a space.
json() {
    printf '%s' "$1" | tr '\001-\037' ' ' | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'
}

# Refuses the tool call with reason $1 and exits 0. The output has the form in which the CLI refuses a text, which
# Claude Code, Codex, and the pi extension read.
deny() {
    printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny",'
    printf '"permissionDecisionReason":"code-slop: %s"}}\n' "$(json "$1")"
    exit 0
}

# Gives the tool call to the user with reason $1 and exits 0. Codex cannot ask, and neither can pi without a UI, which
# the pi extension marks in the event with "has_ui": false, so there the launcher refuses the call.
ask() {
    if printf '%s' "$event" | grep -q '"turn_id"'; then
        deny "$1 Codex cannot ask the user, so code-slop refused the command. Ask the user to run it in a terminal."
    fi
    if printf '%s' "$event" | grep -E -q '"has_ui" *: *false'; then
        deny "$1 pi runs without a UI, so no one could be asked, and code-slop refused the command. Ask the user to run \
it in a terminal."
    fi
    printf '{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"ask",'
    printf '"permissionDecisionReason":"code-slop: %s"}}\n' "$(json "$1")"
    exit 0
}

# Prints the working directory of the event.
eventdir() {
    printf '%s' "$event" | grep -o -E '"cwd" *: *"[^"\\]*"' | head -n 1 | sed -E 's/^"cwd" *: *"(.*)"$/\1/'
}

# Prints the state of the push hooks in worktree $1, as the CLI writes it to the line for the worktree in the file
# guard. The state is the directory in which Git looks for hooks and the hashes of pre-push and code-slop-pre-push, with
# - for a hook that is missing or not executable.
hooksstate() {
    used=$(git -C "$1" rev-parse --path-format=absolute --git-path hooks 2>/dev/null)
    state=$used
    for name in pre-push code-slop-pre-push; do
        hash=-
        [ -f "$used/$name" ] && [ -x "$used/$name" ] && hash=$(git -C "$1" hash-object --no-filters -- "$used/$name" 2>/dev/null)
        state="$state|${hash:--}"
    done
    printf '%s\n' "$state"
}

# Prints text $1 escaped as PushWatch in the CLI writes it to the file guard. A backslash, a line feed, a carriage
# return, and a tab become \\, \n, \r, and \t.
escaped() {
    printf '%s\n' "$1" | sed -e 's/\\/\\\\/g' -e "s/$(printf '\r')/\\\\r/g" -e "s/$(printf '\t')/\\\\t/g" |
        awk '{ printf "%s%s", (NR > 1 ? "\\n" : ""), $0 }'
}

# Prints the root of the worktree that contains the working directory of the event, as the CLI picks it. When that
# directory is outside the repository of the common Git directory $common, it prints the root of the launcher worktree.
eventroot() {
    dirs=$(git -C "$(eventdir)" rev-parse --path-format=absolute --show-toplevel --git-common-dir 2>/dev/null)
    if [ -n "$dirs" ] && [ "$(printf '%s\n' "$dirs" | sed -n 2p)" = "$common" ]; then
        printf '%s\n' "$dirs" | sed -n 1p
    else
        git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null
    fi
}

# Whether the CLI checks what a shell command changed (ADR 016 of code-slop). It does when a reflog below refs/remotes/
# is newer than the file guard, as after a push. A reftable repository keeps its reflogs in the tables below reftable/,
# which every change of a ref replaces, so there a newer table counts. Where the guard can apply, the CLI also checks
# when that file is missing or holds a note that the user has not seen yet. The same holds when the hooks of the
# worktree of the event differ from the hooks that the file records. Without the file and without the decision of a
# CLI, it checks only where a configuration could require review records (see possible).
watched() {
    printf '%s' "$event" | grep -E -i -q '"tool_name" *: *"('"$shells"')"' || return 1
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
    state=$common/code-slop/guard
    # A push since the last check counts under the configuration of the remote commit before the push, even where the
    # turn requires no records.
    [ -f "$state" ] && [ -n "$(find "$common/logs/refs/remotes" "$common/reftable" -type f -newer "$state" 2>/dev/null |
        head -n 1)" ] && return 0
    guarded || return 1
    if [ ! -f "$state" ]; then
        possible
        return
    fi
    tab=$(printf '\t')
    grep -q -E "^(note|change)$tab" "$state" && return 0
    worktree=$(eventroot)
    entry=hooks$tab$(escaped "$worktree")$tab
    [ "$(grep -F "$entry" "$state" | head -n 1)" = "$entry$(escaped "$(hooksstate "$worktree")")" ] || return 0
    return 1
}

# Calls `code-slop hook --guard` for a shell command or an edit tool where the push guard of ADR 016 of code-slop can
# apply. When the CLI exits with 0 or 2, the launcher exits with its answer and its exit code. No CLI with the guard
# decides with a missing runner or a jar without the guard. The launcher then gives every such call to the user where
# the guard could apply (see possible), with the note of the runner as the reason. Elsewhere the function returns, and
# the launcher handles the call as where the guard does not apply.
checked() {
    root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0
    errors=
    if [ ! -f "$runner" ]; then
        reason="the runner $runner is missing, so the guard did not check the tool call. Run code-slop vendor."
    elif ! errors=$(mktemp); then
        reason="a temporary file cannot be created, so the guard did not check the tool call."
    else
        trap 'rm -f "$errors"' EXIT
        trap 'exit 129' HUP
        trap 'exit 130' INT
        trap 'exit 143' TERM
        output=$(printf '%s' "$event" | sh "$runner" hook --root "$root" --guard 2>"$errors")
        code=$?
        if [ "$code" -eq 0 ] || [ "$code" -eq 2 ]; then
            cat "$errors" >&2
            [ -z "$output" ] || printf '%s\n' "$output"
            exit "$code"
        fi
        note=$(grep -v '^[[:space:]]*$' "$errors" | tail -n 1)
        case $note in
        *'unknown option --guard'*) note="$note. The jar has no guard, since it is older than this launcher. Install a \
jar of the release that wrote the launcher, or a later one." ;;
        '') note="the runner printed no note." ;;
        esac
        reason="the guard could not check the tool call (exit $code): $note"
    fi
    possible || return 0
    [ -z "$errors" ] || cat "$errors" >&2
    ask "$reason"
}

if [ "${1:-}" = --session ]; then
    # The plugin runs this launcher from the plugin directory, so CLAUDE_PROJECT_DIR names the repository.
    paths=$(git -C "${CLAUDE_PROJECT_DIR:-.}" rev-parse --path-format=absolute --show-toplevel --git-common-dir \
        2>/dev/null) || exit 0
    root=$(printf '%s\n' "$paths" | sed -n 1p)
    printf '%s' "$event" | grep -E -q \
        -e '"hook_event_name" *: *"(Stop|SubagentStop|UserPromptSubmit)"' \
        -e '"tool_name" *: *"(Agent|SendMessage|SubagentHandback|steer_subagent|subagent)"' ||
        exit 0
    # The checks in the session record hold for the turn. A prompt starts a new turn, so there a configuration of HEAD
    # that can switch a check on counts as well. That is a configuration that is a symbolic link, or that contains the
    # word session or a backslash, which can escape a character of a key. Without a record, the CLI decides wherever
    # HEAD holds a configuration.
    record=$(record "$(printf '%s\n' "$paths" | sed -n 2p)")
    prompt=$(printf '%s' "$event" | grep -E '"hook_event_name" *: *"UserPromptSubmit"')
    if grep -q '"checks":' "$record" 2>/dev/null; then
        grep -E -q '"checks":\[[^]]*"(briefs|reports|replies|deferred-work)"' "$record" ||
            { [ -n "$prompt" ] && committed "$root" HEAD 'session|\\'; } ||
            exit 0
    else
        committed "$root" || exit 0
    fi
    [ -f "$runner" ] || missing
    printf '%s' "$event" | CODE_SLOP_ROOT=$root sh "$runner" hook --root "$root" --session
    exit
fi

# Whether the event edits a file without an extension that starts with #!, as a script does. The CLI picks the language
# of such a file by the interpreter in its shebang line. A relative path is resolved against the cwd of the event.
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

# The events that a check needs. The start and the end of a turn count, and so does a shell command that names git and
# commit. An edit counts when the file has an extension or a name that a language adapter of code-slop reads, or when
# it is Markdown or the baseline (tsv). The configuration code-slop.toml, which holds the baseline path, counts by its
# extension toml. A file name matches at the end of the path, so a longer name such as xDockerfile counts too. A Codex
# patch that deletes such a file counts, and so does an edit of a script without an extension.
#
# Before a tool call, every shell command and every edit tool count where the guard of ADR 016 can apply, since the CLI
# checks them. Elsewhere an edit tool does not count before the call, and a shell command counts when it names a tool
# or an option that posts a text, such as gh, glab, merge_request. or pushOption of git push, or the API of GitHub or
# GitLab. It also counts when a post subcommand follows any program name, as in $GH pr comment. Any other tool counts
# where the turn switches [[hook.post-tools]] on. The launcher reads the command without shell quotes and backslashes
# and with a space for each tab and newline, so "gh", g\h, and gh\<newline> all count as gh. The name of a shell tool
# matches in any case, as the CLI reads it in lowercase.
#
# grep reads the fields of the event in linear time and skips file contents in tool_response, because JSON escapes the
# quotes in them. LauncherTest checks the lists of extensions and file names against the language adapters, and
# PostFormsTest checks the forms of the posts.
extensions='md|tsv|kt|kts|go|ts|tsx|mts|cts|js|jsx|mjs|cjs|swift|sh|bash|bats|py|lua|applescript|jq|awk|pl|pm|sed|service|socket|device|mount|automount|swap|target|path|timer|slice|scope|toml|yaml|yml|xml|plist|xsd|xsl|xslt|dockerfile|containerfile'
names='Dockerfile|Containerfile|shellcheckrc|newsyslog\.conf|newsyslog\.d/[^/"\\]*\.conf'
files='(\.('"$extensions"')|'"$names"')'
command='"command" *: *"([^"\\]|\\.)*'
if printf '%s' "$event" | grep -E -q '"hook_event_name" *: *"PreToolUse"'; then
    if printf '%s' "$event" | grep -E -i -q '"tool_name" *: *"('"$shells"')"'; then
        # Where the guard of ADR 016 of code-slop can apply, the CLI parses every shell command.
        if guarded; then checked; fi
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
    elif printf '%s' "$event" | grep -E -q '"tool_name" *: *"('"$edits"')"'; then
        # Where the guard of ADR 016 of code-slop can apply, the CLI checks the paths of every edit tool.
        if guarded; then checked; fi
        exit 0
    else
        # Any other tool counts only where the configuration of the turn has [[hook.post-tools]]. Without a session
        # record, the CLI decides wherever HEAD holds a configuration.
        common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || exit 0
        record=$(record "$common")
        if grep -q '"checks":' "$record" 2>/dev/null; then
            grep -q '"post-tools"' "$record" || exit 0
        else
            committed "$(dirname "$0")" || exit 0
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
        watched ||
        exit 0
fi

root=$(git -C "$(dirname "$0")" rev-parse --show-toplevel 2>/dev/null) || exit 0
# A prompt starts a turn, for which only the CLI decides again whether the guard of ADR 016 of code-slop can apply. The
# launcher deletes the decision of the last turn first, so that it does not hold when the runner cannot start the CLI.
if printf '%s' "$event" | grep -E -q '"hook_event_name" *: *"UserPromptSubmit"'; then
    common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) &&
        rm -f "$(record "$common" unguarded)"
fi
[ -f "$runner" ] || missing
printf '%s' "$event" | sh "$runner" hook --root "$root"
