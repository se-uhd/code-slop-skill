package de.seuhd.codeslop.models.statechart

import de.seuhd.codeslop.models.Arguments
import de.seuhd.codeslop.models.renderSvg
import de.seuhd.codeslop.models.unknownDiagrams
import de.seuhd.codeslop.models.writeOrCompare
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.system.exitProcess

private const val POSITIONAL = 3

private const val USAGE =
    "statechart <write|check> <model directory> <chart directory> <work directory> " +
        "[--${Arguments.WRITE_COMMAND}=<command> | --${Arguments.WRITE_TASK}=<task>]"

private class Settings(
    val mode: String,
    val models: Path,
    val charts: Path,
    val work: Path,
    val advice: String
)

/**
 * Runs [statecharts] with TLC from [tla2tools] and ends the JVM with exit code 1 when it reports a problem. The `main`
 * function of a repository calls it with the views of its models.
 *
 * @param args the arguments of [statecharts]
 * @param views the view of each model that has a chart, by model name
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
 * Checks the TLA+ model of each view with TLC and writes its report. The mode `write` writes each chart as PlantUML
 * source and SVG. The mode `check` reports broken rules, view sentences for rules that the TLC configuration does not
 * check, charts that differ from their models, and charts without a view.
 *
 * @param args the mode, the model, chart, and work directories, and `--write-command` or `--write-task`
 * @param views the view of each model that has a chart, by model name
 * @param tlc creates the TLC runner once [Arguments.parse] has accepted the arguments
 * @return the problems, or an empty list when each rule holds and each chart is current
 */
fun statecharts(
    args: Array<String>,
    views: Map<String, ChartView>,
    tlc: () -> Tlc
): List<String> {
    val arguments = Arguments.parse(args, POSITIONAL, setOf(Arguments.WRITE_COMMAND, Arguments.WRITE_TASK), USAGE)
    val (models, charts, work) = arguments.positional.map { Path.of(it) }
    val settings = Settings(arguments.mode, models, charts, work, arguments.writeInstruction())
    val runner = tlc()
    val problems = views.flatMap { (name, view) -> process(name, view, settings, runner) }
    if (settings.mode == "write") return problems
    val known = views.keys.flatMap { listOf(charts.resolve("$it.puml"), charts.resolve("$it.svg")) }
    return problems +
        unknownDiagrams(charts, known).map {
            "$it does not belong to a model with a view. Delete it, or add a view for its model."
        }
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
    if (settings.mode == "write") return emptyList()
    val unchecked =
        buildSet {
            addAll(view.rules.keys)
            removeAll(result.rules.toSet())
            remove(BrokenRule.DEADLOCK)
        }
    return buildList {
        addAll(stale.map { "$it differs from the model $name. ${settings.advice}" })
        addAll(result.broken.map { "The model $name breaks the rule ${it.name}. See $reportFile." })
        addAll(
            unchecked.map {
                "The view of the model $name has a sentence for the rule $it, which $name.cfg does not check. " +
                    "Restore the INVARIANT, or delete the sentence when the stakeholder no longer needs the rule."
            }
        )
    }
}

/** Returns the `java` command of the running JVM, which also runs TLC. */
fun javaCommand(): String =
    ProcessHandle
        .current()
        .info()
        .command()
        .orElse("java")

/**
 * Returns the path of tla2tools.jar from the environment variable `TLA2TOOLS`, from the mise install of the version of
 * `http:tla2tools` that the nearest mise.toml pins, or from `mise where http:tla2tools`. The second way works without
 * mise on the `PATH`, as in a build that an IDE starts.
 */
fun tla2tools(): Path = tla2tools(System.getenv(), Path.of("").toAbsolutePath())

internal fun tla2tools(
    environment: Map<String, String>,
    directory: Path,
    mise: String = "mise"
): Path =
    environment["TLA2TOOLS"]?.let { Path.of(it) }
        ?: installedTla2tools(environment, directory)
        ?: miseWhereTla2tools(mise)

internal fun miseWhereTla2tools(mise: String = "mise"): Path {
    val help = "Run `mise install` in the repository, or set TLA2TOOLS to the path of tla2tools.jar."
    val command = ProcessBuilder(mise, "where", "http:tla2tools").redirectError(ProcessBuilder.Redirect.INHERIT)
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

private val MISE_FILES = listOf("mise.toml", ".mise.toml")

private val TLA2TOOLS_PIN = Regex("""^\s*["']http:tla2tools["']\s*=\s*(?:\{.*?\bversion\s*=\s*)?["']([^"']+)["']""")

private fun installedTla2tools(
    environment: Map<String, String>,
    directory: Path
): Path? {
    val version =
        generateSequence(directory) { it.parent }
            .flatMap { dir -> MISE_FILES.asSequence().map { dir.resolve(it) } }
            .filter { it.isRegularFile() }
            .firstNotNullOfOrNull { file -> file.readLines().firstNotNullOfOrNull { TLA2TOOLS_PIN.find(it) } }
            ?.groupValues
            ?.get(1) ?: return null
    return miseDataDirectories(environment)
        .map { it.resolve("installs/http-tla2tools/$version/tla2tools.jar") }
        .firstOrNull { it.isRegularFile() }
}

// External: https://mise.jdx.dev/directories.html The mise data directory, which holds the installed tools.
private fun miseDataDirectories(environment: Map<String, String>): List<Path> {
    val home = environment["HOME"] ?: System.getProperty("user.home")
    return listOfNotNull(
        environment["MISE_DATA_DIR"]?.let { Path.of(it) },
        environment["XDG_DATA_HOME"]?.let { Path.of(it, "mise") },
        environment["LOCALAPPDATA"]?.let { Path.of(it, "mise") },
        Path.of(home, ".local", "share", "mise")
    )
}
