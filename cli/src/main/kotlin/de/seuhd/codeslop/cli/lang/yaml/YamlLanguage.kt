package de.seuhd.codeslop.cli.lang.yaml

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Syntax

/** YAML, with the comments and scalars of [Syntax.Yaml]. It has no test convention. */
class YamlLanguage : LanguageAdapter {
    override val id = "yaml"
    override val extensions = setOf("yaml", "yml")
    override val syntax = Syntax.Yaml
}
