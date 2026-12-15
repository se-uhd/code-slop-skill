package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.vendored.Layout
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The form of the `code-slop-pre-push` call in a hand-written `pre-push` hook, which `vendor --check` reads. The check
 * accepts a closed list of forms and refuses every other hook.
 */
class HookCallTest {
    private fun found(body: String): Boolean = HookCall("#!/bin/sh\n$body\n").stopsPush()

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"\"$$DIR/$$CALLED\" \"$@\" ||\n  exit 1\necho \"other checks passed\"",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 1\ntrap 'rm -f push.log' EXIT",
            $$"exec \"$$DIR/$$CALLED\" \"$@\"",
            $$"exec \"$$DIR/$$CALLED\" \"$@\"\necho unreachable",
            $$"\"$$DIR/$$CALLED\" \"$@\"",
            $$"set -e\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"set -eu\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"set -e\nexec .githooks/$$CALLED \"$@\"",
            $$"refs=$(cat)\nprintf '%s\\n' \"$refs\" | \"$$DIR/$$CALLED\" \"$@\" || exit 1\n" +
                $$"printf '%s\\n' \"$refs\" | git lfs pre-push \"$@\"",
            $$"set -e\nrefs=$(cat)\nprintf \"%s\\n\" \"$refs\" | \"$$DIR/$$CALLED\" \"$@\" || exit 1\necho other"
        ]
    )
    fun `accepts each listed form as the first command, after set -e or set -eu`(body: String) {
        assertThat(found(body)).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["#!/bin/sh", "#!/bin/bash", "#!/usr/bin/env sh", "#!/usr/bin/env bash"])
    fun `accepts the listed lines of the interpreter`(line: String) {
        assertThat(HookCall($$"$$line\n\"$$DIR/$$CALLED\" \"$@\" || exit 1\n").stopsPush()).isTrue()
    }

    @ParameterizedTest
    @ValueSource(strings = ["#!/bin/bash -e", "#!/bin/zsh", "#!/usr/bin/env -S bash -e", "#!/bin/dash", ""])
    fun `refuses a line of the interpreter that the list does not hold`(line: String) {
        assertThat(HookCall($$"$$line\n\"$$DIR/$$CALLED\" \"$@\" || exit 1\n").stopsPush()).isFalse()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"\"$$DIR/$$CALLED\" \"$@\" || true",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 0",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 2",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 1 0",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 1 | tee push.log",
            $$"\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"\"$$DIR/$$CALLED\" \"$@\" &",
            $$"\"$$DIR/$$CALLED\" \"$@\" | tee push.log",
            $$"\"$$DIR/$$CALLED\" || exit 1",
            $$"set -e\n\"$$DIR/$$CALLED\" \"$@\" || echo failed\necho other",
            $$"set -e\n\"$$DIR/$$CALLED\" \"$@\" && echo passed\necho other",
            $$"set -euo pipefail\n\"$$DIR/$$CALLED\" \"$@\"\necho other",
            $$"env -u GIT_DIR \"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"bash \"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"! \"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"(\"$$DIR/$$CALLED\" \"$@\") || exit 1",
            $$"refs=$(cat)\n\"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"refs=$(cat)\nprintf '%s\\n' \"$other\" | \"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"git lfs pre-push \"$@\" | \"$$DIR/$$CALLED\" \"$@\" || exit 1"
        ]
    )
    fun `refuses a call in a form that the list does not hold, such as one that lets the push go on`(body: String) {
        assertThat(found(body)).isFalse()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"# \"$$DIR/$$CALLED\" \"$@\"",
            "echo \"skipping $CALLED for now\"; exit 0",
            $$"make lint\n\"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"trap 'exit 0' EXIT\nexec \"$$DIR/$$CALLED\" \"$@\"",
            $$"exit() { return 0; }\n\"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"main() { \"$$DIR/$$CALLED\" \"$@\" || exit 1; }\nmain \"$@\"",
            $$"if [ -z \"$SKIP\" ]; then \"$$DIR/$$CALLED\" \"$@\" || exit 1; fi",
            $$"set -e\nset +e\n\"$$DIR/$$CALLED\" \"$@\"\necho other"
        ]
    )
    fun `refuses a hook that runs another command first, or the call only in a comment, a function, or a branch`(
        body: String
    ) {
        assertThat(found(body)).isFalse()
    }

    @Test
    fun `names the copy in any text of the hook, so that vendor keeps the stub for each way to run it`() {
        val named =
            listOf(
                $$"main() { \"$$DIR/$$CALLED\" \"$@\"; }\nmain",
                $$"\"$$DIR/$$CALLED\" \"$@\" &",
                $$"out=$(\"$$DIR/$$CALLED\" \"$@\") || exit 1",
                $$"hook=\"$$DIR/$$CALLED\"\n\"$hook\" \"$@\" || exit 1",
                "sh -c 'echo $CALLED'"
            ).map { HookCall("#!/bin/sh\n$it\n").namesCopy() }

        assertThat(named).containsOnly(true)
        assertThat(HookCall("#!/bin/sh\nmake lint\n").namesCopy()).isFalse()
    }

    private companion object {
        const val CALLED = Layout.CALLED_PRE_PUSH
        const val DIR = $$"$(dirname \"$0\")"
    }
}
