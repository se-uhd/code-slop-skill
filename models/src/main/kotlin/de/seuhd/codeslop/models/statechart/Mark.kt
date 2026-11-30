package de.seuhd.codeslop.models.statechart

/** Whether the model states of a chart state break a rule. */
enum class Mark {
    NONE,
    BREAKS,
    MAY_BREAK
}
