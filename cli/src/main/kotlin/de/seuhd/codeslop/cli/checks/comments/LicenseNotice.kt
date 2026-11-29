package de.seuhd.codeslop.cli.checks.comments

/**
 * The license notice of a source file, which its authors or a third party wrote and which no comment rule and no
 * writing rule changes. A comment group with the text of a license or an SPDX line is a notice anywhere in the file.
 * The first comment group with text is a notice also when it holds only a copyright line.
 */
object LicenseNotice {
    private val NOTICE =
        Regex(
            listOf(
                """SPDX-License-Identifier:""",
                """Licensed under\b""",
                """Permission is hereby granted""",
                """Permission to use, copy, modify""",
                """This program is free software""",
                """Use of this source code is governed by""",
                """This Source Code Form is subject to the terms of the Mozilla Public License""",
                """Redistribution and use in source and binary forms""",
                "THE SOFTWARE IS PROVIDED \"AS IS\"",
                """GNU (?:Lesser |Affero )?General Public License"""
            ).joinToString("|"),
            RegexOption.IGNORE_CASE
        )
    private val COPYRIGHT =
        Regex(
            listOf(
                """^(?:copyright\b|\(c\)\s|\u00a9)""",
                """\bcopyright\s+(?:\(c\)\s*|\u00a9\s*)?\d{4}""",
                """\ball rights reserved\b"""
            ).joinToString("|"),
            RegexOption.IGNORE_CASE
        )

    /** Whether the [lines] of a comment group are a license notice, where [first] tells the first group with text. */
    fun holds(
        lines: List<String>,
        first: Boolean
    ): Boolean =
        lines.asSequence().any { NOTICE.containsMatchIn(it) || (first && COPYRIGHT.containsMatchIn(it.trim())) }
}
