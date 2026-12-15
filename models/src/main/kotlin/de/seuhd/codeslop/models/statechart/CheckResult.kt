package de.seuhd.codeslop.models.statechart

/**
 * The result of checking a model with TLC.
 *
 * @property graph the complete state graph
 * @property rules the INVARIANTs of the configuration
 * @property broken the broken INVARIANTs in the order of the configuration, followed by a deadlock if there is one
 */
class CheckResult(
    val graph: StateGraph,
    val rules: List<String>,
    val broken: List<BrokenRule>
)
