#!/bin/sh
# Stands in for code-slop-hook.sh in PiExtensionTest: appends each event to FAKE_LOG, prints the file FAKE_STOP at the
# end of a turn, and prints FAKE_STDERR with the exit code FAKE_EXIT after a tool call.
event=$(cat)
printf '%s\n' "$event" >>"$FAKE_LOG"
case $event in
    *'"hook_event_name":"Stop"'*) [ -f "${FAKE_STOP:-}" ] && cat "$FAKE_STOP" ;;
    *'"hook_event_name":"PostToolUse"'*) [ -n "${FAKE_STDERR:-}" ] && printf '%s\n' "$FAKE_STDERR" >&2 && exit "${FAKE_EXIT:-0}" ;;
esac
exit 0
