#!/bin/sh
# The hook launcher of this checkout of code-slop, which Claude Code, Codex, and pi run through .claude/settings.json,
# .codex/hooks.json, and the pi extension, as they run the launcher that `code-slop vendor` writes into another
# repository. It runs the launcher of the plugin with the jar that the checkout builds in cli/build/libs, so that
# code-slop checks its own changes with its own code. It sets CODE_SLOP_JAR even when the variable names another jar,
# since the code of another release can pass a change that the checks of the checkout refuse (docs/design.md, "Hooks in
# a code-slop checkout").
root=$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd) || exit 1
CODE_SLOP_JAR=$root/cli/build/libs exec sh "$root/plugins/code-slop/hooks/code-slop-hook.sh" "$@"
