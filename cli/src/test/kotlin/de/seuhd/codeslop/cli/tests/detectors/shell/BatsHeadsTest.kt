package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Scanner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * The Bats detectors read a command after a reserved word, a brace, or a function head by its name and its negation.
 * `ignored-check-status` does not take a command in the condition of `if`, `elif`, `while`, or `until` as a check of
 * the test.
 */
class BatsHeadsTest {
    @TempDir
    lateinit var work: Path

    private fun lines(
        rule: String,
        test: String,
        bash: String = "5.2",
        candidates: Boolean = false
    ): List<Int> {
        val repository = Repository(work)
        repository.write("bin/tool.sh", "#!/bin/sh\necho \"the import stopped before the last record\"\n")
        repository.write("tests/a.bats", test.trimIndent() + "\n")
        val config = Config(Toml.parse("[tests.bats]\nbash = \"$bash\"\n"))
        val result = Scanner(repository.root, config).scan(listOf("tests/a.bats"))
        return (if (candidates) result.candidates else result.errors).filter { it.rule == rule }.map { it.line }
    }

    @Test
    fun `takes a negated grep behind then as no check that the text is present`() {
        val test =
            $$"""
            @test "the import ends" {
                run bin/tool.sh
                if true; then ! grep -q "the import stopped before the last record" <<<"$output"; fi
                grep -q "the import stopped before the last record" <<<"$output"
            }
            """

        assertThat(lines("repeats-production-text", test)).containsExactly(4)
    }

    @Test
    fun `finds a negation and a sleep behind then, a brace, or do, and no self comparison that a negation turns`() {
        val test =
            $$"""
            @test "behind reserved words" {
                run bin/tool.sh
                if true; then ! grep -q error <<<"$output"; fi
                { ! grep -q warning <<<"$output"; }
                for f in a b; do ! grep -q info "$f"; done
                if true; then sleep 5; fi
                if true; then [ "$SECONDS" -lt 10 ]; fi
                if true; then ! [ "$output" = "$output" ]; fi
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test)).containsExactly(3, 4, 5, 8)
        assertThat(lines("fixed-sleep", test)).containsExactly(6)
        assertThat(lines("uncontrolled-clock-or-locale", test, candidates = true)).containsExactly(7)
        assertThat(lines("always-passing-test", test)).isEmpty()
    }

    @Test
    fun `a command of a condition of if, elif, while, or until is no ignored check, also below Bash 4_1`() {
        val test =
            $$"""
            @test "conditions" {
                run bin/tool.sh
                if grep -q stopped <<<"$output" && grep -q early <<<"$output"; then
                    echo both
                elif [ "$status" -ne 0 ] && [ -n "$output" ]; then
                    echo failed
                fi
                while [[ ! -f done.txt ]]; do
                    touch done.txt
                done
                if [[ $output != *"the import stopped before the last record"* ]]; then
                    echo running
                fi
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test, bash = "3.2")).isEmpty()
    }

    @Test
    fun `takes a negated command, a third command, and a line after an operator as part of the condition`() {
        val test =
            $$"""
            @test "conditions" {
                run bin/tool.sh
                if ! grep -q stopped <<<"$output"; then
                    echo running
                fi
                until ! grep -q waiting <<<"$output"; do
                    run bin/tool.sh
                done
                if [ "$status" -eq 0 ] && [ -n "$output" ] && grep -q done <<<"$output"; then
                    echo done
                elif ! grep -q f log && ! grep -q g log && ! grep -q h log; then
                    echo none
                fi
                if [[ -n "$output" ]] &&
                    ! grep -q stopped <<<"$output"; then
                    echo ok
                fi
                while ! grep -q ready log ||
                    ! grep -q done log; do
                    sleep 1
                done
                if true; then
                    ! grep -q stopped <<<"$output"
                fi
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test, bash = "3.2")).containsExactly(23)
    }

    @Test
    fun `takes the lines up to then or do as a condition, also after a bare if or a heredoc, and else as a body`() {
        val test =
            $$"""
            @test "conditions over lines" {
                run bin/tool.sh
                if
                    [ "$status" -eq 0 ] && [ -n "$output" ]
                then
                    echo ok
                fi
                while
                    ! grep -q ready log
                do
                    sleep 1
                done
                until [ -z "$x" ] && [ "$status" -eq 0 ] && [ -n "$output" ]; do
                    run bin/tool.sh
                done
                if false; then
                    :
                else [ "$output" = ok ] && [ "$status" -eq 0 ]
                fi
                if grep -q ok <<EOF &&
            ready
            EOF
                    [ "$status" -eq 0 ] && [ "$output" = ok ]; then
                    echo ok
                fi
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test, bash = "3.2")).containsExactly(18)
    }

    @Test
    fun `reads a subshell in parentheses, and takes a check in it as ignored unless its list ends the test`() {
        val test =
            $$"""
            @test "subshells" {
                run bin/tool.sh
                (sleep 2)
                (! grep -q error <<<"$output")
                ( [ -n "$output" ] && [ "$status" -eq 0 ] )
                { ! grep -q warning <<<"$output"; }
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("fixed-sleep", test)).containsExactly(3)
        assertThat(lines("ignored-check-status", test)).containsExactly(4, 5, 6)
    }

    @Test
    fun `takes a negated check as last only when no command of the test follows it, also in a subshell or a branch`() {
        val ends =
            $$"""
            @test "ends in a subshell and a branch" {
                run bin/tool.sh
                (cd /tmp; ! grep -q error <<<"$output")
                if true; then ! grep -q warning <<<"$output"; fi
            }
            """
        val branches =
            $$"""
            @test "ends in an if with two branches" {
                run bin/tool.sh
                if [ -n "$output" ]; then
                    ! grep -q error <<<"$output"
                else
                    ! grep -q warning log
                fi
            }
            """

        assertThat(lines("ignored-check-status", ends)).containsExactly(3)
        assertThat(lines("ignored-check-status", branches)).containsExactly(4)
    }

    @Test
    fun `takes a check as ignored when an and or a pipe follows its subshell`() {
        val test =
            $$"""
            @test "subshell lists" {
                run bin/tool.sh
                ( [ "$status" -eq 1 ] && [ "$output" = x ] ) && echo checked
                ( cd /; ! grep -q . /etc/hosts ) && echo checked
                ( [ -f a ] && [ -f b ] ) | cat
                echo first && ( [ -n "$output" ] )
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test).distinct()).containsExactly(3, 4, 5)
    }

    @Test
    fun `reads a check and a date behind a wrapper, also by its path and in backquotes`() {
        val test =
            $$"""
            @test "wrapped" {
                run bin/tool.sh
                env LC_ALL=C grep -q x <<<"$output" && echo found
                timeout 5 grep -q y <<<"$output" && echo found
                now=$(command date +%Y)
                now=$(TZ=UTC env date +%Y)
                now=`date +%Y`
                now=$(date -u -d @0 +%s)
                out=$(/usr/bin/env sleep 2)
                run /usr/bin/env jq -e '.a == .a' data.json
                [ "$status" -eq 0 ]
                command [ "$SECONDS" -lt 10 ]
                command [ "$output" = "$output" ]
                ! env LC_ALL=C grep -q error <<<"$output"
            }
            """

        assertThat(lines("ignored-check-status", test)).containsExactly(3, 4)
        assertThat(lines("uncontrolled-clock-or-locale", test, candidates = true)).containsExactly(5, 6, 7, 12)
        assertThat(lines("fixed-sleep", test)).containsExactly(9)
        assertThat(lines("always-passing-test", test)).containsExactly(10, 13)
        assertThat(lines("broad-expected-failure", test)).containsExactly(14)
    }

    @Test
    fun `takes a production text in a substitution of a grep behind a wrapper as asserted`() {
        val grep = $$"grep -q \"$(basename 'the import stopped before the last record')\" <<<\"$output\""
        val test = "@test \"searched\" {\n    run bin/tool.sh\n    $grep\n    env LC_ALL=C $grep\n}"

        assertThat(lines("repeats-production-text", test)).containsExactly(3, 4)
    }

    @Test
    fun `reads a list after a subshell over lines, a redirection after true, and a date over lines at its line`() {
        val test =
            $$"""
            @test "lines" {
                run bin/tool.sh
                (
                    cd /tmp
                    [ "$status" -eq 1 ]
                ) && echo checked
                [ -f "$BATS_TMPDIR/x" ] || true 2>/dev/null
                now=$(
                    date +%s
                )
                grep -q while <<<"$output" && [ "$status" -eq 0 ]
                x=$(echo "$(date +%s)")
                flock /tmp/lock env X=1 sleep 2
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("ignored-check-status", test)).containsExactly(5, 11)
        assertThat(lines("swallowed-failure", test)).containsExactly(7)
        assertThat(lines("uncontrolled-clock-or-locale", test, candidates = true)).containsExactly(9, 12)
        assertThat(lines("fixed-sleep", test)).containsExactly(13)
    }

    @Test
    fun `takes a negated grep behind then as the last command of a test, and reads a test on one line by its words`() {
        val test =
            $$"""
            @test "last" {
                run bin/tool.sh
                [ "$status" -eq 0 ]
                if true; then ! grep -q error log; fi
            }
            """
        val inline = SourceFile("tests/a.bats", ShellLanguage(), "@test \"x\" { run tool; }\n")
        val head = BatsTests.commands(ShellCommands(inline), BatsTests.tests(inline).single(), 1).first()

        assertThat(lines("broad-expected-failure", test)).containsExactly(4)
        assertThat(listOf(head.name, head.offset)).containsExactly("run", inline.text.indexOf("run"))
    }

    @Test
    fun `reads the last command of a subshell over lines and a check before the closing parenthesis`() {
        val test =
            $$"""
            @test "ends in a subshell" {
                bin/tool.sh
                (
                    cd /tmp
                    ! grep -q error build.log
                )
            }
            @test "compares in a subshell" {
                run bin/tool.sh
                ( [ "$output" = "$output" ] )
            }
            """

        assertThat(lines("broad-expected-failure", test)).containsExactly(5)
        assertThat(lines("always-passing-test", test)).containsExactly(10)
    }

    @Test
    fun `ends a condition and a subshell in a string over lines at the string`() {
        val tests =
            listOf("if", "while", "until", "elif", "(").map { word ->
                "@test \"string\" {\n    run node -e '\n$word (x) {\n'\n    ! grep -q error log\n" +
                    $$"    [ \"$status\" -eq 0 ]\n}\n"
            }

        assertThat(tests.map { lines("ignored-check-status", it) }).containsOnly(listOf(5))
    }

    @Test
    fun `reads a sleep in a substitution behind any wrapper and a jq call behind the value of an option`() {
        val test =
            $$"""
            @test "wrapped" {
                out=$(env LC_ALL=C sleep 2)
                out=$(nohup sleep 2)
                out=$(exec sleep 2)
                out="$(echo "$(timeout 5 sleep 2)")"
                run env -u LC_ALL jq -e '.a == .a' data.json
                [ "$status" -eq 0 ]
            }
            """

        assertThat(lines("fixed-sleep", test)).containsExactly(2, 3, 4, 5)
        assertThat(lines("always-passing-test", test)).containsExactly(6)
    }

    @Test
    fun `reads a declaration of a test on one line from the offsets of its own words`() {
        val test =
            $$"""
            @test "prints `x`" { local v=1; [ "$v" = 1 ]; }
            @test "masks" { local w=$(date); [ -n "$w" ]; }
            """

        assertThat(lines("ignored-check-status", test)).containsExactly(2)
    }
}
