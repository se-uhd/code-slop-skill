package de.seuhd.codeslop.models.statechart

import de.seuhd.codeslop.models.Arguments
import de.seuhd.codeslop.models.renderSvg
import de.seuhd.codeslop.models.writeOrCompare
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.system.exitProcess

/** The task that writes the charts, which the message about a chart that differs names unless `--write-task` does. */
const val STATECHART_TASK = ":models:statecharts"

private const val POSITIONAL = 3

private const val WRITE_TASK = "write-task"

private const val USAGE =
    "statechart <write|check> <model directory> <chart directory> <work directory> [--$WRITE_TASK=<task>]"

private class Settings(
    val mode: String,
    val models: Path,
    val charts: Path,
    val work: Path,
    val task: String
)

/**
 * Runs [statecharts] with TLC from [tla2tools] and ends the JVM with exit code 1 when it reports a problem. The `main`
 * function of a repository calls it with the view of each of its models.
 *
 * @param args the arguments of [statecharts]
 * @param views the view of each model with a chart, by the name of the model
 */
fun runStatecharts(
    args: Array<String>,
    views: Map<String, ChartView>
) {
    val problems = statecharts(args, views) { Tlc(javaCommand(), tla2tools()) }
    if (problems.isNotEmpty()) {
        System.err.println(problems.joinToString("\n"))
        exitProcess(1)
    }
}

/**
 * Checks the model of each view with TLC and writes its report. The mode `write` writes the chart of each model as
 * PlantUML source and as SVG. The mode `check` reports each broken rule and each chart that differs from its model.
 *
 * @param args the mode (`write` or `check`), the directories of the models, the charts, and the files of TLC, and
 *   optionally `--write-task=<task>`, the Gradle task that the message about a chart that differs names
 * @param views the view of each model with a chart, by the name of the model
 * @param tlc creates the runner of TLC after the arguments are checked
 * @return the problems, which is empty when each rule holds and each chart is current
 */
fun statecharts(
    args: Array<String>,
    views: Map<String, ChartView>,
    tlc: () -> Tlc
): List<String> {
    val arguments = Arguments.parse(args, POSITIONAL, setOf(WRITE_TASK), USAGE)
    val (models, charts, work) = arguments.positional.map { Path.of(it) }
    val settings = Settings(arguments.mode, models, charts, work, arguments.option(WRITE_TASK, STATECHART_TASK))
    val runner = tlc()
    return views.flatMap { (name, view) -> process(name, view, settings, runner) }
}

private fun process(
    name: String,
    view: ChartView,
    settings: Settings,
    tlc: Tlc
): List<String> {
    val work = settings.work.resolve(name)
    work.toFile().deleteRecursively()
    val result = tlc.check(settings.models.resolve("$name.tla"), settings.models.resolve("$name.cfg"), work)
    val chart = buildChart(view, result.graph, result.broken)
    val source = toPlantUml(chart, view.rules, name)
    val reportFile = work.resolve("report.txt")
    reportFile.writeText(report(name, view, result, chart))
    println(reportFile.readText())
    val files =
        mapOf(
            settings.charts.resolve("$name.puml") to source,
            settings.charts.resolve("$name.svg") to renderSvg(source)
        )
    val stale = writeOrCompare(settings.mode, settings.charts, files)
    val broken = if (settings.mode == "write") emptyList() else result.broken
    return stale.map { "$it differs from the model $name. Run `gradle ${settings.task}` and commit it." } +
        broken.map { "The model $name breaks the rule ${it.name}. See $reportFile." }
}

/** Returns the `java` command of the running JVM, which also runs TLC. */
fun javaCommand(): String =
    ProcessHandle
        .current()
        .info()
        .command()
        .orElse("java")

/**
 * Returns the path of tla2tools.jar: the environment variable `TLA2TOOLS`, or else the jar that mise installed for the
 * tool `http:tla2tools` of mise.toml.
 */
fun tla2tools(): Path {
    System.getenv("TLA2TOOLS")?.let { return Path.of(it) }
    val help = "Run `mise install` in the repository, or set TLA2TOOLS to the path of tla2tools.jar."
    val command = ProcessBuilder("mise", "where", "http:tla2tools").redirectError(ProcessBuilder.Redirect.INHERIT)
    val failure = "Cannot run mise to find tla2tools.jar."
    val process = runCatching { command.start() }.getOrElse { error("$failure $help ($it)") }
    val directory =
        process.inputStream
            .bufferedReader()
            .readLines()
            .lastOrNull { it.isNotBlank() }
            ?.trim()
    check(process.waitFor() == 0) { "Cannot find tla2tools.jar. $help" }
    return Path.of(checkNotNull(directory) { "mise printed no directory for tla2tools.jar. $help" }, "tla2tools.jar")
}
