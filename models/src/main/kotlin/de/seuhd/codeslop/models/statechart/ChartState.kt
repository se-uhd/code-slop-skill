package de.seuhd.codeslop.models.statechart

/**
 * A state of a chart, which stands for all model states with the same label.
 *
 * @property path the labels of the parent states, followed by the label of this state
 * @property mark [Mark.BREAKS] when each of its model states breaks a rule, and [Mark.MAY_BREAK] when some do
 * @property rules the rules that its model states break
 */
data class ChartState(
    val path: List<String>,
    val mark: Mark,
    val rules: Set<String>
)
