package de.seuhd.codeslop.cli.checks.comments

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.writing.Sources
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path

/** The license notice of a file, which is no comment for the comment rules and no prose for the writing rules. */
class LicenseNoticeTest {
    @TempDir
    private lateinit var dir: Path

    private fun check(
        files: Map<String, String>,
        toml: String
    ): List<String> {
        val repository = GitRepository.init(dir.resolve("repo"))
        files.forEach { (path, text) -> repository.write(path, text) }
        val request = CheckRequest(repository.root, Config(Toml.parse(toml)), CheckTarget.Files(emptyList()))
        return CommentCheck().check(request).violations.map {
            "${it.path}:${it.line} ${RULE.find(it.message)?.groupValues?.get(1) ?: "-"}"
        }
    }

    private fun prose(text: String): List<Int> {
        val file = SourceFile("p.go", checkNotNull(Languages.byId("go")), text)
        val groups = CommentExtractor(CommentSyntax.NONE, ExemptionComment(emptyList(), emptySet())).groups(file)
        return Sources.comments(file.path, groups).map { it.line }
    }

    @Test
    fun `a copyright and an SPDX line above the package clause are no comment of the comment rules`() {
        val code =
            "// Copyright IBM Corp. 2016, 2025\n// SPDX-License-Identifier: MPL-2.0\n\npackage p\n\n" +
                "func F() {\n\t// A plain comment.\n\tg()\n}\n"

        assertThat(check(mapOf("p/p.go" to code), GO)).containsExactly("p/p.go:7 comment-is-a-pointer")
    }

    @Test
    fun `a license notice that documents the package keeps no limit of a doc comment`() {
        val code =
            "// Copyright 2017 The Go Authors. All rights reserved.\n// Use of this source code is governed by a " +
                "BSD-style\n// license that can be found in the LICENSE file.\npackage p\n"

        assertThat(check(mapOf("p/p.go" to code), "$GO" + "max-package-lines = 2\n")).isEmpty()
    }

    @Test
    fun `a notice of a license holds anywhere, and a copyright line counts only in the first comment`() {
        val code =
            "package p\n\n// The code comes from another package.\n//\n// Copyright (c) 2012 Miki Tebeka.\n\n" +
                "func F() {\n\t// Permission is hereby granted, free of charge, to any person.\n\tg()\n" +
                "\t// Copyright 2020 Someone.\n\th()\n}\n"

        assertThat(check(mapOf("p/p.go" to code), GO)).containsExactly("p/p.go:10 comment-is-a-pointer")
    }

    @Test
    fun `after a shebang and an encoding line, the license notice is the first comment with text`() {
        val code =
            "#!/usr/bin/env python3\n# -*- coding: utf-8 -*-\n\n# SPDX-License-Identifier: Apache-2.0\n\n" +
                "# A plain comment.\nx = 1\n"

        assertThat(check(mapOf("bin/run.py" to code), "[comments]\nlanguages = [\"python\"]\n"))
            .containsExactly("bin/run.py:6 comment-is-a-pointer")
    }

    @Test
    fun `a copyright line after a shebang and an encoding line is the license notice of the file`() {
        val code =
            "#!/usr/bin/env python3\n# -*- coding: utf-8 -*-\n\n# Copyright 2020 A. Person\n\n# A comment.\nx = 1\n"

        assertThat(check(mapOf("bin/run.py" to code), "[comments]\nlanguages = [\"python\"]\n"))
            .containsExactly("bin/run.py:6 comment-is-a-pointer")
    }

    @Test
    fun `a block comment with a license notice is no pointer of comment-is-a-pointer and short-pointer`() {
        val code =
            "/*\n * Copyright (c) 2013-2016 Dave Collins\n *\n * Permission to use, copy, modify, and distribute " +
                "this software\n * for any purpose.\n */\n\nexport const a = 1;\n"

        assertThat(check(mapOf("src/a.ts" to code), "[comments]\nlanguages = [\"typescript\"]\n")).isEmpty()
    }

    @Test
    fun `the writing rules and the avoided words leave the license notice to its authors and read other comments`() {
        val long =
            "THE SOFTWARE IS PROVIDED \"AS IS\" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS " +
                "SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS AND IN NO EVENT SHALL THE " +
                "AUTHOR BE LIABLE FOR ANY SPECIAL DAMAGES WHATSOEVER"
        val code =
            "// Copyright (c) 2013 Dave Collins\n// ${long.replace("\"", "“")}.\n\npackage p\n\n" +
                "// F returns the warranty of the cache, which the long sentence of this comment explains in many " +
                "words that a reader of the code has to read twice before the point of the sentence is clear to " +
                "the reader.\nfunc F() {}\n"
        val toml =
            "$GO[writing]\nkinds = [\"comment\"]\n[vocabulary.avoid]\nwarranty = \"promise\"\n" +
                "warranties = \"promises\"\n"

        assertThat(
            check(mapOf("p/p.go" to code), toml)
        ).containsExactly("p/p.go:6 no-avoided-words-in-comments", "p/p.go:6 sentence-within-word-limit")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Licensed under the Apache License, Version 2.0",
            "This program is free software: you can redistribute it",
            "This Source Code Form is subject to the terms of the Mozilla Public License",
            "Redistribution and use in source and binary forms, with or without",
            "under the terms of the GNU General Public License",
            "(c) 2020 A. Person",
            "© 2020 A. Person",
            "All rights reserved."
        ]
    )
    fun `the first comment of a file with a notice of a license or a copyright is the license notice`(line: String) {
        assertThat(prose("// $line\npackage p\n\nfunc F() {\n\t// A comment.\n}\n")).containsExactly(5)
    }

    @Test
    fun `a comment that names a copyright in a sentence is no license notice`() {
        assertThat(prose("// The parser keeps the copyright line of a file.\npackage p\n")).containsExactly(1)
    }

    private companion object {
        val RULE = Regex("""\(([a-z]+(?:-[a-z]+)+)[:)]""")
        const val GO = "[comments]\nlanguages = [\"go\"]\n"
    }
}
