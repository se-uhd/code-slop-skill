package de.seuhd.codeslop.cli.support

import de.seuhd.codeslop.cli.config.Config

/**
 * The paths of the `[install]` table that the tests name, as a repository names them in its configuration, since
 * `install-vendored-copy` has no default for them. [config] adds the keys of [TABLE] to the other entries of
 * `[install]`.
 */
object InstallLayout {
    const val SKILLS = ".claude/skills"
    const val AGENT_SKILLS = ".agents/skills"
    const val PLUGIN_DIR = ".claude/code-slop"
    const val WRAPPER_SCRIPT = "$PLUGIN_DIR/hooks/run-code-slop.sh"

    /** The keys `skills-dir` and `plugin-dir` with the paths above. */
    val TABLE: Map<String, Any> = mapOf("skills-dir" to listOf(SKILLS, AGENT_SKILLS), "plugin-dir" to PLUGIN_DIR)

    /** The keys of [TABLE] as the lines of an `[install]` table in TOML. */
    const val TOML: String = "skills-dir = [\"$SKILLS\", \"$AGENT_SKILLS\"]\nplugin-dir = \"$PLUGIN_DIR\"\n"

    /** A configuration with an `[install]` table of [TABLE] and [entries], which replace the keys of [TABLE]. */
    fun config(
        vararg entries: Pair<String, Any>,
        other: Map<String, Any> = emptyMap()
    ): Config = Config(other + ("install" to TABLE + entries))
}
