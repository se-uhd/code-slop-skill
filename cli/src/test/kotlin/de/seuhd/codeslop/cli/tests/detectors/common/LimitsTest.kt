package de.seuhd.codeslop.cli.tests.detectors.common

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/**
 * The names of a limit that `boundary-from-production-constant` reads in every language. A name holds a word of a
 * limit, ends with a unit of time in the plural after another part, or starts with a prefix of the configuration. The
 * names come from seuhd-infra, pi-mattermost, pi-mail, and campus-coffee-consumption on 2026-12-03.
 */
class LimitsTest {
    @Test
    fun `finds a word of a limit as a part of a name, and a prefix of the repository`() {
        val names =
            listOf("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum", "WATCH_FOR_MS", "MAXIMAL", "TITLELIMIT")

        assertThat(names.filter { Limits.limit(it, emptyList()) })
            .containsExactly("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum", "WATCH_FOR_MS")
        assertThat(names.filter { Limits.limit(it, listOf("TITLELIMIT")) })
            .containsExactly("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum", "WATCH_FOR_MS", "TITLELIMIT")
    }

    @ParameterizedTest(name = "{0} is a limit: {1}")
    @CsvSource(
        "MAX_TITLE, true",
        "TITLE_LIMIT, true",
        "maxNote, true",
        "CACHE_SECONDS, true",
        "RETRY_SECONDS, true",
        "WELCOME_WAIT_MS, true",
        "SHOW_DELAY_MS, true",
        "PENDING_MS, true",
        "TOKEN_TTL_HOURS, true",
        "MAC_UPDATE_EXPIRE_HOURS, true",
        "STALE_DAYS, true",
        "timeoutMillis, true",
        "intervalMs, true",
        "POLL_NANOS, true",
        "RETENTION_WEEKS, true",
        "TERM_MONTHS, true",
        "KEEP_YEARS, true",
        "GRACE_MINS, true",
        "READ_SECS, true",
        "WAIT_MICROS, true",
        "MINUTES_PER_HOUR, false",
        "MILLIS_PER_SECOND, false",
        "TOTP_FIXED_EPOCH_SECOND, false",
        "DAY_NAMES, false",
        "DAYS, false",
        "MS, false",
        "SECONDS_SHOWN, false",
        "SCHEMA, false",
        "LOG_BYTES, false",
        "MINUTES, false"
    )
    fun `reads a word of a limit or a unit of time at the end of a name`(
        name: String,
        limit: Boolean
    ) {
        assertThat(Limits.limit(name, emptyList())).isEqualTo(limit)
    }

    @ParameterizedTest(name = "{0} with the prefix {1}: {2}")
    @CsvSource("MM_BACKUP_KEEP, MM_, true", "GITLAB_BACKUP_KEEP, MM_, false", "CAP_ITEMS, CAP_, true")
    fun `adds the prefixes of a repository`(
        name: String,
        prefix: String,
        limit: Boolean
    ) {
        assertThat(Limits.limit(name, listOf(prefix))).isEqualTo(limit)
    }
}
