package de.seuhd.codeslop.cli.vendor

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** The form of the call of `code-slop-pre-push` in an own hook `pre-push`, which `vendor --check` reads. */
class HookCallTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"exec \"$$DIR/$$CALLED\" \"$@\"",
            $$"sh \"$$DIR/$$CALLED\" \"$@\" || exit 1",
            $$"bash -e -- \"$$DIR/$$CALLED\" \"$@\"",
            $$"make lint\nif [ -n \"$SKIP\" ]; then exit 0; fi\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"[ -z \"$CI\" ] || exit 0\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"false && echo skipped\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"false && make lint || \"$$DIR/$$CALLED\" \"$@\"",
            $$"exec 2>&1\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"set -eu\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"set -o errexit\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit\necho \"other checks passed\"",
            $$"if [ -z \"$SKIP\" ]; then \"$$DIR/$$CALLED\" \"$@\"; fi",
            $$"LC_ALL=C \"$$DIR/$$CALLED\" \"$@\"",
            $$"bash -o errexit \"$$DIR/$$CALLED\" \"$@\""
        ]
    )
    fun `counts a call by its path, through exec or a shell, and after a conditional exit`(body: String) {
        assertThat(HookCall("#!/bin/sh\n$body\n").found()).isTrue()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            $$"# \"$$DIR/$$CALLED\" \"$@\"",
            "echo \"skipping $CALLED for now\"; exit 0",
            $$"exit 0\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"exec git lfs pre-push \"$@\"\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"false && \"$$DIR/$$CALLED\" \"$@\"",
            $$"false && make lint && \"$$DIR/$$CALLED\" \"$@\"",
            $$"true || \"$$DIR/$$CALLED\" \"$@\"",
            "sh -c 'echo $CALLED'",
            $$"\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"\"$$DIR/$$CALLED\" \"$@\" &",
            $$"\"$$DIR/$$CALLED\" \"$@\" | tee push.log",
            $$"\"$$DIR/$$CALLED\" \"$@\" || exit 0\necho \"other checks passed\"",
            $$"set -e\n\"$$DIR/$$CALLED\" \"$@\" && echo passed\necho \"other checks passed\"",
            $$"set -e\nset +e\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"set -e\nset +o errexit\n\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"",
            $$"set -e\n\"$$DIR/$$CALLED\" \"$@\" | tee push.log",
            $$"if [ -n \"$SKIP\" ]; then :; fi\nexit 0\n\"$$DIR/$$CALLED\" \"$@\"",
            $$"sh -c \"$$DIR/$$CALLED\" \"$@\""
        ]
    )
    fun `refuses a name in a comment or a string, a dead call, and a call whose exit code does not stop the push`(
        body: String
    ) {
        assertThat(HookCall("#!/bin/sh\n$body\n").found()).isFalse()
    }

    @Test
    fun `reads set -e from the line of the interpreter`() {
        val script = $$"\"$$DIR/$$CALLED\" \"$@\"\necho \"other checks passed\"\n"

        assertThat(HookCall("#!/bin/sh -e\n$script").found()).isTrue()
        assertThat(HookCall("#!/bin/sh\n$script").found()).isFalse()
    }

    private companion object {
        const val CALLED = Layout.CALLED_PRE_PUSH
        const val DIR = $$"$(dirname \"$0\")"
    }
}
