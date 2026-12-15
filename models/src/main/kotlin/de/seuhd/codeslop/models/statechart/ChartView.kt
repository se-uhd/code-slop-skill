package de.seuhd.codeslop.models.statechart

/**
 * The title, labels, and rule sentences of the chart of one TLA+ model, written for its reader, such as the stakeholder
 * of a requirement, in the terms of the glossary instead of variable names. Each model with a chart has one view, which
 * the repository passes to [runStatecharts].
 */
interface ChartView {
    /** The title at the top of the chart. */
    val title: String

    /** The sentence that states each rule of the model for the reader, by the name of its INVARIANT. */
    val rules: Map<String, String>

    /**
     * Returns the path of the chart state for [state]: the labels of its parent states, followed by its own label.
     * Model states with the same label form one chart state.
     *
     * @param state a state of the model
     */
    fun state(state: ModelState): List<String>

    /**
     * Returns the arrow label for a step, such as `a customer cancels an order`, or null to hide the step.
     *
     * @param action the name of the TLA+ action that takes the step
     * @param from the state before the step
     * @param to the state after the step
     */
    fun step(
        action: String,
        from: ModelState,
        to: ModelState
    ): String?

    /**
     * The panels of the chart by title, each with the actions that it draws arrows for, such as one panel for the steps
     * of a user and one for the steps of an admin. Each panel draws every state. Without panels, the chart is one
     * diagram with all arrows.
     */
    val panels: Map<String, Set<String>> get() = emptyMap()
}
