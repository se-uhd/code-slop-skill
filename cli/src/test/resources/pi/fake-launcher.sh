#!/bin/sh
# Stands in for code-slop-hook.sh in PiExtensionTest: appends each event to FAKE_LOG, sleeps FAKE_SLEEP seconds, prints
# line n of the file FAKE_STOP at the nth end of a turn, and prints FAKE_STDERR with the exit code FAKE_EXIT after a
# tool call.
PATH=/usr/bin:/bin:$PATH
event=$(cat)
printf '%s\n' "$event" >>"$FAKE_LOG"
[ -n "${FAKE_SLEEP:-}" ] && sleep "$FAKE_SLEEP"
case $event in
    *'"hook_event_name":"Stop"'*)
        [ -f "${FAKE_STOP:-}" ] && sed -n "$(grep -c '"hook_event_name":"Stop"' "$FAKE_LOG")p" "$FAKE_STOP"
        ;;
    *'"hook_event_name":"PostToolUse"'*) [ -n "${FAKE_STDERR:-}" ] && printf '%s\n' "$FAKE_STDERR" >&2 && exit "${FAKE_EXIT:-0}" ;;
esac
exit 0
