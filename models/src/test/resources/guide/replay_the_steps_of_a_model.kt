// The code of the app that the examples of the section "Replay the steps of a model" use.
package de.seuhd.codeslop.models.guide.replay_the_steps_of_a_model

import de.seuhd.codeslop.models.statechart.ModelState
import java.nio.file.Path

val MODEL: Path get() = TODO()

val CONFIG: Path get() = TODO()

val SCALES = listOf(1, 1_000)

class Request

object MoneyMapping {
    fun requests(action: String, from: ModelState, to: ModelState): List<Request> = TODO()
}

class MoneyApp(state: ModelState, scale: Int) {
    fun modelState(): ModelState = TODO()
}

fun replay(app: MoneyApp, action: String, request: Request): Unit = TODO()
