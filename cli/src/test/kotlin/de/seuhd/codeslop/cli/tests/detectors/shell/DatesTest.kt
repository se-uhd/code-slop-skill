package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.ShellCommands
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** A `date` call does not read the clock or the time zone when it prints a fixed instant in UTC or as seconds. */
class DatesTest {
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "date +%s | true",
            "date -d 2026-10-31T00:00:00Z +%s | false",
            "date -d 2026-03-24T19:52:03Z +%s | false",
            "date -d 2026-03-01 +%s | true",
            $$"date -u -d \"@$end\" '+%Y-%m-%d %H:%M UTC' | false",
            $$"date -d \"@$end\" '+%Y-%m-%d %H:%M UTC' | true",
            "date -d @1764237600 +%s | false",
            "date -u -d 2026-03-01 +%s | false",
            "date --utc --date @0 +%Y | false",
            "date --universal --date=2026-03-01T10:00 +%F | false",
            "TZ=UTC date -d 2026-03-01 '+%F %T' | false",
            "TZ=\"Etc/UTC0\" date -d 2026-03-01 +%F | false",
            "TZ=Europe/Berlin date -d 2026-03-01 +%F | true",
            "date -d 2026-03-01 +%s TZ=UTC | true",
            "date --date=2026-03-24T19:52:03+01:00 +%s | false",
            "date -d2026-03-24T19:52:03Z +%s%% | false",
            "date -d '2026-03-24 19:52 UTC' +%s | false",
            "date -u -d tomorrow +%s | true",
            "date -u -d @0 | true",
            "date -u -d @0 '+%a %d %b' | true",
            "date -d 2026-10-31T00:00:00Z +%H | true",
            "date -d | true"
        ]
    )
    fun `finds whether a call of date reads the clock or depends on the time zone`(
        command: String,
        uncontrolled: Boolean
    ) {
        val file = SourceFile("a.bats", ShellLanguage(), command)

        assertThat(Dates.uncontrolled(ShellCommands(file).commands(1).single())).isEqualTo(uncontrolled)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "date +%Y | date +%Y",
            "command date +%Y | date +%Y",
            "env TZ=UTC date -d @0 +%s | TZ=UTC date -d @0 +%s",
            "TZ=UTC nohup date -d @0 +%s | TZ=UTC date -d @0 +%s",
            "/usr/bin/env -u LC_ALL /bin/date +%s | /bin/date +%s"
        ]
    )
    fun `reads the call of date behind a wrapper with the assignments before it`(
        command: String,
        called: String
    ) {
        val file = SourceFile("a.bats", ShellLanguage(), command)

        assertThat(Dates.called(ShellCommands(file).commands(1).single())?.text).isEqualTo(called)
    }

    @ParameterizedTest
    @ValueSource(strings = ["echo date", "command -v date", "env -S date"])
    fun `does not read a call of date from another command, a query, or a string of env`(command: String) {
        val file = SourceFile("a.bats", ShellLanguage(), command)

        assertThat(Dates.called(ShellCommands(file).commands(1).single())).isNull()
    }
}
