package de.seuhd.codeslop.models.alloy

import de.seuhd.codeslop.models.Arguments
import de.seuhd.codeslop.models.renderSvg
import de.seuhd.codeslop.models.unknownDiagrams
import de.seuhd.codeslop.models.writeOrCompare
import edu.mit.csail.sdg.ast.Command
import edu.mit.csail.sdg.ast.Sig
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.system.exitProcess

/** The scope of the Alloy runs that derive the multiplicity at the source end of an arrow. */
const val REFERRER_SCOPE = 4

/** The task that writes the diagrams, which a message about a stale diagram names unless `--write-task` does. */
const val CLASS_DIAGRAM_TASK = ":models:classDiagrams"

private const val POSITIONAL = 2

private const val WRITE_TASK = "write-task"

private const val MODEL_NAME_IN = "model-name-in"

private const val VALUE_SIGS = "value-sigs"

private const val USAGE =
    "class-diagram <write|check> <model directory> <diagram directory> [--$WRITE_TASK=<task>] " +
        "[--$MODEL_NAME_IN=title|caption] [--$VALUE_SIGS=<sig>,<sig>]"

/** The place where a class diagram names the file of its Alloy model. */
enum class ModelNameIn {
    /** The title ends with the file name, and the caption names only the Alloy Analyzer. */
    TITLE,

    /** The caption names the file, and the title is only the start of the header comment of the model. */
    CAPTION
}

/**
 * The settings of a class diagram.
 *
 * @property modelNameIn the place where the diagram names the file of its model
 * @property valueSigs the sigs that stand for values rather than classes
 */
data class ClassDiagramOptions(
    val modelNameIn: ModelNameIn = ModelNameIn.CAPTION,
    val valueSigs: Set<String> = AlloyModel.VALUE_SIGS
)

/**
 * Runs [classDiagrams] and ends the JVM with exit code 1 when it reports a problem.
 *
 * @param args the arguments of [classDiagrams]
 */
fun main(args: Array<String>) {
    val problems = classDiagrams(args)
    if (problems.isNotEmpty()) {
        System.err.println(problems.joinToString("\n"))
        exitProcess(1)
    }
}

/**
 * Writes or checks the class diagram of each Alloy model in a directory. The mode `write` writes the diagram as
 * PlantUML source and as SVG. The mode `check` reports each assertion with a counterexample, each diagram that differs
 * from its model, and each diagram without a model.
 *
 * @param args the mode (`write` or `check`), the directory of the Alloy models, the directory of the diagrams, and
 *   optionally `--write-task=<task>`, `--model-name-in=title|caption`, and `--value-sigs=<sig>,<sig>`
 * @return the problems, or an empty list in the mode `write`
 */
fun classDiagrams(args: Array<String>): List<String> {
    val arguments = Arguments.parse(args, POSITIONAL, setOf(WRITE_TASK, MODEL_NAME_IN, VALUE_SIGS), USAGE)
    val (models, diagrams) = arguments.positional.map { Path.of(it) }
    val place = arguments.option(MODEL_NAME_IN, ModelNameIn.CAPTION.name).uppercase()
    require(place in ModelNameIn.entries.map { it.name }) { "Unknown place $place. Usage: $USAGE" }
    val valueSigs = arguments.option(VALUE_SIGS, AlloyModel.VALUE_SIGS.joinToString(","))
    val options =
        ClassDiagramOptions(
            ModelNameIn.valueOf(place),
            valueSigs
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        )
    val results =
        models.listDirectoryEntries("*.als").sorted().associate { model ->
            model.nameWithoutExtension to classDiagram(model.nameWithoutExtension, model.readText(), options)
        }
    val files =
        results
            .flatMap { (name, result) ->
                listOf(
                    diagrams.resolve("$name.puml") to result.source,
                    diagrams.resolve("$name.svg") to EndLabelPlacement.place(renderSvg(result.source))
                )
            }.toMap()
    val task = arguments.option(WRITE_TASK, CLASS_DIAGRAM_TASK)
    val stale =
        writeOrCompare(arguments.mode, diagrams, files).map { "$it differs from its model. Run `gradle $task`." }
    if (arguments.mode == "write") return stale
    val broken =
        results.flatMap { (name, result) ->
            result.brokenAssertions.map {
                "The Alloy model $name.als breaks the assertion $it: The Alloy Analyzer found a counterexample. " +
                    "Run the check of the assertion in the Alloy Analyzer to see the counterexample."
            }
        }
    val unknown =
        unknownDiagrams(diagrams, files.keys).map {
            "$it is the class diagram of no Alloy model in $models. Delete it, or restore its model."
        }
    return broken + stale + unknown
}

private class ClassDiagram(
    val source: String,
    val brokenAssertions: List<String>
)

/**
 * Returns the PlantUML source of the class diagram of the Alloy model [name]. Each class sig becomes a class, each
 * abstract sig with one sigs an enum, each other abstract sig an abstract class with an arrow from each sig that
 * extends it, a field that refers to a value sig or an enum an attribute, and a field that refers to a class sig an
 * arrow. Two runs of the Alloy Analyzer derive the multiplicity at the source end of each arrow, and the legend lists
 * the facts and whether each assertion holds. The title is the start of the header comment of the model.
 *
 * @param name the name of the model, such as `DomainModel`
 * @param text the source of the model
 * @param options the place of the file name and the value sigs
 */
fun toClassDiagram(
    name: String,
    text: String,
    options: ClassDiagramOptions = ClassDiagramOptions()
): String = classDiagram(name, text, options).source

private fun classDiagram(
    name: String,
    text: String,
    options: ClassDiagramOptions
): ClassDiagram {
    val parsed = AlloyModel.parse(text, options.valueSigs)
    val classes = parsed.drawnClasses()
    val classNames = classes.map { it.name }.toSet()
    val variables = Variables(parsed)
    val references =
        classes.flatMap { sig ->
            sig.fields.filter { it.target in classNames }.map { Reference(sig.name, it.label, it.target, variables) }
        }
    val model = AlloyModel.parse(text + references.joinToString("") { it.commands() }, options.valueSigs)
    val arrows = references.map { it.arrow(model) }
    val checks =
        model.world.allCommands
            .filter { it.check }
            .associateWith { model.execute(it).satisfiable() }
    val source =
        buildString {
            appendLine("@startuml")
            appendLine("!pragma layout smetana")
            appendLine("hide methods")
            appendLine("skinparam classAttributeIconSize 0")
            appendLine("title ${title(name, text, options.modelNameIn)}")
            model.drawnClasses().forEach { appendClass(it, classNames) }
            model.enumSigs.forEach { sig ->
                appendLine("enum ${sig.name} {")
                model.children(sig.name).forEach { appendLine("  $it") }
                appendLine("}")
            }
            model.drawnClasses().forEach { sig ->
                val parent = (sig as? Sig.PrimSig)?.parent?.name
                if (parent in classNames) appendLine("$parent <|-- ${sig.name}")
            }
            arrows.forEach { appendLine(it) }
            appendRules(model, checks)
            appendLine("caption ${caption(name, options.modelNameIn)}")
            appendLine("@enduml")
        }
    return ClassDiagram(source, checks.filterValues { it }.keys.map { it.label })
}

private fun AlloyModel.drawnClasses(): List<Sig> {
    val drawn = (classSigs + abstractClassSigs).toSet()
    return world.allReachableUserDefinedSigs.filter { it in drawn }
}

private fun caption(
    name: String,
    modelNameIn: ModelNameIn
): String =
    when (modelNameIn) {
        ModelNameIn.TITLE -> {
            "Multiplicities at the source ends of the arrows were derived with the Alloy Analyzer " +
                "(scope $REFERRER_SCOPE)."
        }

        ModelNameIn.CAPTION -> {
            "The classes come from the Alloy model $name.als, and the Alloy Analyzer derived the " +
                "multiplicities\\nat the source ends of the arrows (scope $REFERRER_SCOPE)."
        }
    }

private fun title(
    name: String,
    text: String,
    modelNameIn: ModelNameIn
): String {
    val comment = Regex("""/\*(.*?)\*/""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
    val subject =
        comment
            ?.lines()
            ?.joinToString(" ") { it.trim().removePrefix("*").trim() }
            ?.trim()
            ?.substringBefore(" (")
            ?.substringBefore(".")
            ?.removePrefix("The ")
            ?.replaceFirstChar { it.uppercase() }
    val file = if (modelNameIn == ModelNameIn.TITLE) "$name.als" else name
    return when {
        subject.isNullOrBlank() -> "Classes of $file"
        modelNameIn == ModelNameIn.TITLE -> "$subject ($file)"
        else -> subject
    }
}

private fun StringBuilder.appendClass(
    sig: Sig,
    classNames: Set<String>
) {
    appendLine("${if (sig.isAbstract != null) "abstract class" else "class"} ${sig.name} {")
    sig.fields.filter { it.target !in classNames }.forEach { field ->
        val suffix =
            when (field.multiplicity) {
                "one" -> ""
                "seq" -> " [*] {seq}"
                else -> " [${uml(field.multiplicity)}]"
            }
        appendLine("  ${field.label} : ${field.target}$suffix")
    }
    appendLine("}")
}

private fun StringBuilder.appendRules(
    model: AlloyModel,
    checks: Map<Command, Boolean>
) {
    val facts = model.world.allFacts.map { it.a.removePrefix("this/") }
    if (facts.isEmpty() && checks.isEmpty()) return
    appendLine("legend right")
    appendLine("|= Rule |= Kind |= Result |")
    facts.forEach { appendLine("| $it | fact | assumed |") }
    checks.forEach { (check, counterexample) ->
        appendLine("| ${check.label} | assertion | ${if (counterexample) "breaks" else "holds"} |")
    }
    appendLine("endlegend")
}

private fun uml(keyword: String): String =
    when (keyword) {
        "one" -> "1"
        "lone" -> "0..1"
        "some" -> "1..*"
        else -> "*"
    }

/** The names of the variables of the run commands, which no sig or field of [model] has, so that none hides one. */
private class Variables(
    model: AlloyModel
) {
    private val taken =
        model.world.allReachableUserDefinedSigs
            .flatMap { sig -> listOf(sig.name) + sig.fields.map { it.label } }
            .toSet()
    private val suffix: String =
        generateSequence("") { "${it}_" }.first { candidate -> NAMES.none { "$it$candidate" in taken } }
    val target = "t$suffix"
    val source = "s$suffix"
    val first = "s1$suffix"
    val second = "s2$suffix"

    private companion object {
        private val NAMES = listOf("t", "s", "s1", "s2")
    }
}

private class Reference(
    private val source: String,
    private val field: String,
    private val target: String,
    private val variables: Variables
) {
    private val label = "Referrers_${source}_$field"

    /**
     * Returns two run commands for the model. The first finds an object of [target] that no object of [source] refers
     * to, and the second an object that two objects of [source] refer to.
     */
    fun commands(): String {
        val t = variables.target
        val (s, s1, s2) = listOf(variables.source, variables.first, variables.second)
        val none = "some $t: $target | no $s: $source | $t in $s.$field"
        val several = "some $t: $target | some disj $s1, $s2: $source | $t in $s1.$field and $t in $s2.$field"
        return "\nrun ${label}_none { $none } for $REFERRER_SCOPE\n" +
            "run ${label}_several { $several } for $REFERRER_SCOPE\n"
    }

    /**
     * Returns the arrow of the reference in PlantUML.
     *
     * @param model the model with the commands of [commands], which give the multiplicity at the source end
     */
    fun arrow(model: AlloyModel): String {
        val field =
            model
                .drawnClasses()
                .single { it.name == source }
                .fields
                .single { it.label == this.field }
        val none = model.execute("${label}_none").satisfiable()
        val several = model.execute("${label}_several").satisfiable()
        val referrers =
            when {
                none && several -> "*"
                none -> "0..1"
                several -> "1..*"
                else -> "1"
            }
        return "$source \"$referrers\" --> \"${uml(field.multiplicity)}\" $target : ${this.field}"
    }
}
