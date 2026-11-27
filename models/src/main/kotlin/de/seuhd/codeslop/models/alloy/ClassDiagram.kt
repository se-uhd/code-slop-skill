package de.seuhd.codeslop.models.alloy

import de.seuhd.codeslop.models.Arguments
import de.seuhd.codeslop.models.renderSvg
import de.seuhd.codeslop.models.writeOrCompare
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
 * Runs [classDiagrams] and ends the JVM with exit code 1 when a diagram differs from its model.
 *
 * @param args the arguments of [classDiagrams]
 */
fun main(args: Array<String>) {
    val stale = classDiagrams(args)
    if (stale.isNotEmpty()) {
        System.err.println(stale.joinToString("\n"))
        exitProcess(1)
    }
}

/**
 * Writes or checks the class diagram of each Alloy model in a directory. The mode `write` writes the diagram as
 * PlantUML source and as SVG. The mode `check` reports each diagram that differs from its model.
 *
 * @param args the mode (`write` or `check`), the directory of the Alloy models, the directory of the diagrams, and
 *   optionally `--write-task=<task>`, `--model-name-in=title|caption`, and `--value-sigs=<sig>,<sig>`
 * @return a message for each diagram that differs, which is empty in the mode `write`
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
    val files =
        models.listDirectoryEntries("*.als").sorted().flatMap { model ->
            val name = model.nameWithoutExtension
            val source = toClassDiagram(name, model.readText(), options)
            listOf(
                diagrams.resolve("$name.puml") to source,
                diagrams.resolve("$name.svg") to EndLabelPlacement.place(renderSvg(source))
            )
        }
    val task = arguments.option(WRITE_TASK, CLASS_DIAGRAM_TASK)
    return writeOrCompare(arguments.mode, diagrams, files.toMap()).map {
        "$it differs from its model. Run `gradle $task`."
    }
}

/**
 * Returns the PlantUML source of the class diagram of the Alloy model [name]. Each class sig becomes a class, each
 * abstract sig with one sigs an enum, a field of a value sig or an enum an attribute, and a field of a class sig an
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
): String {
    val classes = AlloyModel.parse(text, options.valueSigs).classSigs
    val classNames = classes.map { it.name }.toSet()
    val references =
        classes.flatMap { sig ->
            sig.fields.filter { it.target in classNames }.map { Reference(sig.name, it.label, it.target) }
        }
    val model = AlloyModel.parse(text + references.joinToString("") { it.commands() }, options.valueSigs)
    return buildString {
        appendLine("@startuml")
        appendLine("!pragma layout smetana")
        appendLine("hide methods")
        appendLine("skinparam classAttributeIconSize 0")
        appendLine("title ${title(name, text, options.modelNameIn)}")
        model.classSigs.forEach { appendClass(it, classNames) }
        model.enumSigs.forEach { sig ->
            appendLine("enum ${sig.name} {")
            model.children(sig.name).forEach { appendLine("  $it") }
            appendLine("}")
        }
        references.forEach { appendLine(it.arrow(model)) }
        appendRules(model)
        appendLine("caption ${caption(name, options.modelNameIn)}")
        appendLine("@enduml")
    }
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
    appendLine("class ${sig.name} {")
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

private fun StringBuilder.appendRules(model: AlloyModel) {
    val facts = model.world.allFacts.map { it.a.removePrefix("this/") }
    val checks = model.world.allCommands.filter { it.check }
    if (facts.isEmpty() && checks.isEmpty()) return
    appendLine("legend right")
    appendLine("|= Rule |= Kind |= Result |")
    facts.forEach { appendLine("| $it | fact | assumed |") }
    checks.forEach {
        val result = if (model.execute(it).satisfiable()) "breaks" else "holds"
        appendLine("| ${it.label} | assertion | $result |")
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

private class Reference(
    val source: String,
    val field: String,
    val target: String
) {
    private val label = "Referrers_${source}_$field"

    /**
     * Returns two run commands for the model. The first finds an object of [target] that no object of [source] refers
     * to, and the second an object that two objects of [source] refer to.
     */
    fun commands(): String {
        val none = "some t: $target | no s: $source | t in s.$field"
        val several = "some t: $target | some disj s1, s2: $source | t in s1.$field and t in s2.$field"
        return "\nrun ${label}_none { $none } for $REFERRER_SCOPE\n" +
            "run ${label}_several { $several } for $REFERRER_SCOPE\n"
    }

    /**
     * Returns the arrow of the reference in PlantUML.
     *
     * @param model the model with the commands of [commands], which give the multiplicity at the tail
     */
    fun arrow(model: AlloyModel): String {
        val field =
            model.classSigs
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
