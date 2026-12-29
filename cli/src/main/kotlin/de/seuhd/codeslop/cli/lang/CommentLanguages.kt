package de.seuhd.codeslop.cli.lang

/**
 * A language without test files, such as a configuration file format, of which the checks read only the comments and
 * the string literals. Such a language needs no adapter class of its own and is a row of [CommentLanguages].
 */
class CommentLanguage(
    override val id: String,
    override val syntax: Syntax,
    override val extensions: Set<String> = emptySet(),
    override val fileNames: List<String> = emptyList(),
    override val interpreters: List<String> = emptyList()
) : LanguageAdapter

/** The languages without test files, one value per language, each with the source of its comment syntax. */
object CommentLanguages {
    /** AppleScript, after the AppleScript Language Guide: `--` and `#` line comments and nested `(* *)` blocks. */
    val APPLESCRIPT =
        CommentLanguage(
            id = "applescript",
            extensions = setOf("applescript"),
            interpreters = listOf("osascript"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("--", "#"),
                    blockComment = "(*" to "*)",
                    nestedBlockComments = true,
                    strings = listOf(StringForm("\""))
                )
        )

    /**
     * awk, after POSIX: `#` comments, strings in double quotes, and regular expressions between slashes where an
     * expression starts, such as `/^p/` or `$0 ~ /#/`.
     */
    val AWK =
        CommentLanguage(
            id = "awk",
            extensions = setOf("awk"),
            interpreters = listOf("awk", "gawk", "mawk", "nawk"),
            syntax = Syntax.CLike(lineComments = listOf("#"), strings = listOf(StringForm("\"")), regexLiterals = true)
        )

    /**
     * Dockerfile and Containerfile, after the Dockerfile reference: a line that starts with `#` is a comment, a `#`
     * after an instruction belongs to its arguments, and the body of a heredoc, such as that of `RUN <<EOF`, is a
     * string.
     */
    val DOCKERFILE =
        CommentLanguage(
            id = "dockerfile",
            extensions = setOf("dockerfile", "containerfile"),
            fileNames = listOf("Dockerfile", "Containerfile"),
            syntax = Syntax.CLike(lineComments = listOf("#"), lineStartComments = true, heredocs = true)
        )

    /**
     * jq, after the jq manual: `#` comments, which continue on the next line after an odd number of backslashes, and
     * strings in double quotes with interpolations in `\(...)`, also over several lines.
     */
    val JQ =
        CommentLanguage(
            id = "jq",
            extensions = setOf("jq"),
            interpreters = listOf("jq"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("#"),
                    strings = listOf(StringForm("\"", multiLine = true, interpolation = "\\(" to ")")),
                    continuedComments = true
                )
        )

    /**
     * Lua, after the Lua 5.4 manual: `--` line comments, and block comments and strings in long brackets of any level,
     * such as `--[==[ ]==]`. No profile covers busted, the Lua test framework, so Lua has no test files.
     */
    val LUA =
        CommentLanguage(
            id = "lua",
            extensions = setOf("lua"),
            interpreters = listOf("lua", "luajit"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("--"),
                    strings = listOf(StringForm("\""), StringForm("'")),
                    longBrackets = true
                )
        )

    /**
     * The configuration of newsyslog, `newsyslog.conf` or a file in `newsyslog.d`, after the manual newsyslog.conf(5):
     * a `#` opens a comment to the end of the line unless a backslash precedes it.
     */
    val NEWSYSLOG =
        CommentLanguage(
            id = "newsyslog",
            fileNames = listOf("newsyslog.conf", "**/newsyslog.d/*.conf"),
            syntax = Syntax.CLike(lineComments = listOf("#"), escapedComments = true)
        )

    /**
     * Perl, after perlsyn: a comment is a line that starts with `#`, because a `#` after code can be part of `$#array`
     * or the delimiter of a pattern, such as `s#a#b#`. Strings in quotes can span lines.
     */
    val PERL =
        CommentLanguage(
            id = "perl",
            extensions = setOf("pl", "pm"),
            interpreters = listOf("perl"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("#"),
                    strings = listOf(StringForm("\"", multiLine = true), StringForm("'", multiLine = true)),
                    lineStartComments = true
                )
        )

    /**
     * sed, after POSIX: a comment is a line that starts with `#`, because a `#` after a command can be part of a
     * pattern, such as `s/#//g`.
     */
    val SED =
        CommentLanguage(
            id = "sed",
            extensions = setOf("sed"),
            interpreters = listOf("sed", "gsed"),
            syntax = Syntax.CLike(lineComments = listOf("#"), lineStartComments = true)
        )

    /**
     * The rc file of ShellCheck, `.shellcheckrc` or `shellcheckrc`: a `#` outside a quoted value opens a comment to the
     * end of the line, as ShellCheck 0.11.0 reads it.
     */
    val SHELLCHECKRC =
        CommentLanguage(
            id = "shellcheckrc",
            fileNames = listOf(".shellcheckrc", "shellcheckrc"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("#"),
                    strings = listOf(StringForm("\"", escapes = false), StringForm("'", escapes = false))
                )
        )

    private val UNIT_SUFFIXES =
        setOf("service", "socket", "device", "mount", "automount", "swap", "target", "path", "timer", "slice", "scope")

    /**
     * The unit files of systemd by the suffixes of the unit types, after systemd.syntax(7): a line that starts with `#`
     * or `;` is a comment, and a value contains neither a comment nor a string literal.
     */
    val SYSTEMD =
        CommentLanguage(
            id = "systemd",
            extensions = UNIT_SUFFIXES,
            syntax = Syntax.CLike(lineComments = listOf("#", ";"), lineStartComments = true)
        )

    /**
     * TOML, after TOML 1.0.0: a `#` outside a string opens a comment. A basic string in double quotes has escapes, a
     * literal string in single quotes has none, and both span lines in three quotes.
     */
    val TOML =
        CommentLanguage(
            id = "toml",
            extensions = setOf("toml"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("#"),
                    strings =
                        listOf(
                            StringForm("\"\"\"", multiLine = true, lastOfRun = true),
                            StringForm("'''", escapes = false, multiLine = true, lastOfRun = true),
                            StringForm("\""),
                            StringForm("'", escapes = false)
                        )
                )
        )

    /**
     * XML, after XML 1.0, also Apple property lists, XML schemas, and XML stylesheets: a comment is a block between
     * `<!--` and `-->`, and a CDATA section is a string, in which `<!--` does not open a comment.
     */
    val XML =
        CommentLanguage(
            id = "xml",
            extensions = setOf("xml", "plist", "xsd", "xsl", "xslt"),
            syntax =
                Syntax.CLike(
                    lineComments = emptyList(),
                    blockComment = "<!--" to "-->",
                    strings = listOf(StringForm("<![CDATA[", "]]>", escapes = false, multiLine = true))
                )
        )

    /** YAML, after YAML 1.2, with the comments and scalars of [Syntax.Yaml]. */
    val YAML = CommentLanguage(id = "yaml", extensions = setOf("yaml", "yml"), syntax = Syntax.Yaml)

    /** The rows that [Languages.all] adds after the adapter classes. */
    val all: List<CommentLanguage> =
        listOf(APPLESCRIPT, AWK, DOCKERFILE, JQ, LUA, NEWSYSLOG, PERL, SED, SHELLCHECKRC, SYSTEMD, TOML, XML, YAML)

    /**
     * Groovy in Gradle build files, after the syntax chapter of the Groovy documentation: `//` and `/* */` comments,
     * strings in single, double, and triple quotes, slashy strings such as `/a+/`, and `$/a/$`.
     */
    val GROOVY =
        CommentLanguage(
            id = "groovy",
            extensions = setOf("gradle"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("//"),
                    blockComment = "/*" to "*/",
                    strings =
                        listOf(
                            StringForm("\"\"\"", multiLine = true, interpolation = $$"${" to "}"),
                            StringForm("'''", multiLine = true),
                            StringForm("\"", interpolation = $$"${" to "}"),
                            StringForm("'"),
                            StringForm("$/", "/$", escapes = false, multiLine = true)
                        ),
                    regexLiterals = true
                )
        )

    /** JSON with the comments `//` and `/* */`, which Jest strips from `jest.config.json` with strip-json-comments. */
    val JSON =
        CommentLanguage(
            id = "json",
            extensions = setOf("json"),
            syntax =
                Syntax.CLike(
                    lineComments = listOf("//"),
                    blockComment = "/*" to "*/",
                    strings = listOf(StringForm("\""))
                )
        )

    /** A properties file, after the class `java.util.Properties`: a line whose first character is `#` or `!`. */
    val PROPERTIES =
        CommentLanguage(
            id = "properties",
            extensions = setOf("properties"),
            syntax = Syntax.CLike(lineComments = listOf("#", "!"), lineStartComments = true)
        )

    /** The formats of build files in which only the comparison of the thresholds reads the comments (ADR 029). */
    val buildFiles: List<CommentLanguage> = listOf(GROOVY, JSON, PROPERTIES)
}
