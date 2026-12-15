#!/bin/sh
# Stands in for code-slop-hook.sh in PiExtensionTest: appends each event to FAKE_LOG, with --session to FAKE_LOG.session,
# and the CODE_SLOP_JAR of each run to FAKE_LOG.jar. It sleeps FAKE_SLEEP seconds, prints line n of the file FAKE_STOP
# at the nth end of a turn, prints FAKE_POST and FAKE_STDERR with the exit code FAKE_EXIT after a tool call, FAKE_PRE
# before one, and FAKE_SESSION for an event with --session. With FAKE_FAIL, it prints FAKE_FAIL to stderr for every
# event and exits 1, as the runner does when a check cannot run.
PATH=/usr/bin:/bin:$PATH
event=$(cat)
printf '%s\n' "${CODE_SLOP_JAR:-}" >>"$FAKE_LOG.jar"
if [ -n "${FAKE_FAIL:-}" ]; then
    printf '%s\n' "$FAKE_FAIL" >&2
    exit 1
fi
if [ "${1:-}" = --session ]; then
    printf '%s\n' "$event" >>"$FAKE_LOG.session"
    [ -n "${FAKE_SESSION:-}" ] && printf '%s\n' "$FAKE_SESSION"
    exit 0
fi
printf '%s\n' "$event" >>"$FAKE_LOG"
[ -n "${FAKE_SLEEP:-}" ] && sleep "$FAKE_SLEEP"
case $event in
    *'"hook_event_name":"PreToolUse"'*) [ -n "${FAKE_PRE:-}" ] && printf '%s\n' "$FAKE_PRE" ;;
    *'"hook_event_name":"Stop"'*)
        [ -f "${FAKE_STOP:-}" ] && sed -n "$(grep -c '"hook_event_name":"Stop"' "$FAKE_LOG")p" "$FAKE_STOP"
        ;;
    *'"hook_event_name":"PostToolUse"'*)
        [ -n "${FAKE_POST:-}" ] && printf '%s\n' "$FAKE_POST"
        [ -n "${FAKE_STDERR:-}" ] && printf '%s\n' "$FAKE_STDERR" >&2 && exit "${FAKE_EXIT:-0}"
        ;;
esac
exit 0
