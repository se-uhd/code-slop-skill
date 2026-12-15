package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.review.ReviewConfig
import java.nio.file.Path

/**
 * The texts that `vendor` of code-slop [version] writes into the repository at [root] for its configuration [config],
 * and the copies that hold them. It does not read the test files or the hooks of the repository, so that `Scanner` and
 * `Weakening` can leave out the vendored copies without the `vendor` command.
 */
class VendoredTexts internal constructor(
    root: Path,
    config: Config,
    plugin: Resources,
    version: String
) {
    internal val layout: Layout =
        Layout(
            config.table("vendor"),
            plugin,
            version,
            GitHooksPath.of(config).takeIf { config.bool(ReviewConfig.REQUIRED) == true }
        )
    internal val contents = Contents(plugin, layout)
    internal val copies = Copies(root)

    /**
     * Whether [path] is a vendored copy (GLOSSARY): a path that `vendor` writes under this layout or an earlier one,
     * whatever its bytes.
     */
    fun isCopy(path: String): Boolean = layout.manages(path)

    companion object {
        /**
         * The directory that holds the shared copy of the catalogs, the manifest, and the repository configuration.
         * Each skill copy names the catalog path relative to its own directory ([Layout.skillText]).
         */
        const val DATA_DIR = ".claude/code-slop"

        /** The manifest of the vendored copies, unless `[vendor] manifest` holds another path. */
        const val MANIFEST = "$DATA_DIR/vendor.tsv"

        /** The manifest path that `manifest` in the `[vendor]` table [vendor] names, or else [MANIFEST]. */
        fun manifest(vendor: Config): String = vendor.string("manifest") ?: MANIFEST

        /**
         * The texts of the scripts that only start the CLI, the runner and `mutation-run.sh` of the shell sampler, as
         * the plugin holds them and as `vendor` writes them under the layout of [config]. The push guard takes a run of
         * such a script for a call of the CLI with the arguments of the script (docs/design.md, Push guard).
         */
        fun cliScripts(
            config: Config,
            plugin: Resources = Resources.bundled()
        ): Set<String> {
            val sampler = plugin.read(SAMPLER)
            val layout = runCatching { Layout(config.table("vendor"), plugin, "") }.getOrNull()
            val texts = listOfNotNull(plugin.read(Layout.RUNNER_SCRIPT), sampler, layout?.catalogText(SAMPLER, sampler))
            return texts.filter { it.isNotEmpty() }.toSet()
        }

        private const val SAMPLER = "${Layout.MUTATION}/shell-sampler/mutation-run.sh"

        /**
         * The texts of [version] for the configuration [config] of [root], or null when `vendor` refuses [config], such
         * as for a value of the wrong type or a problem with the layout. Then no file counts as a copy, and a scan
         * reads every file.
         */
        fun of(
            root: Path,
            config: Config,
            version: String,
            plugin: Resources = Resources.bundled()
        ): VendoredTexts? =
            try {
                VendoredTexts(root, config, plugin, version).takeIf { it.layout.problems.isEmpty() }
            } catch (_: ConfigException) {
                null
            }
    }
}
