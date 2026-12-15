package de.seuhd.codeslop.models.alloy

import edu.mit.csail.sdg.alloy4.A4Reporter
import edu.mit.csail.sdg.ast.Command
import edu.mit.csail.sdg.ast.Expr
import edu.mit.csail.sdg.ast.ExprBinary
import edu.mit.csail.sdg.ast.ExprConstant
import edu.mit.csail.sdg.ast.ExprUnary
import edu.mit.csail.sdg.ast.Sig
import edu.mit.csail.sdg.parser.CompModule
import edu.mit.csail.sdg.parser.CompUtil
import edu.mit.csail.sdg.translator.A4Options
import edu.mit.csail.sdg.translator.A4Solution
import edu.mit.csail.sdg.translator.TranslateAlloyToKodkod
import java.nio.file.Path

/**
 * An Alloy model of classes, read with the API of the Alloy Analyzer. A sig that is not abstract, not a one sig, and
 * not in [valueSigs] is a class. An abstract sig that one sigs extend is an enum, and another abstract sig is an
 * abstract class. A field is a property, and a function that takes no parameters and returns a constant is the bound
 * of a value rule.
 *
 * @property world the parsed model with its facts, assertions, functions, and commands
 * @property valueSigs the sigs that stand for values rather than classes, such as `Text`
 */
class AlloyModel(
    val world: CompModule,
    val valueSigs: Set<String> = VALUE_SIGS
) {
    /** The sigs that stand for classes, in the order of the model. */
    val classSigs: List<Sig>
        get() =
            world.allReachableUserDefinedSigs.filter {
                it.isAbstract == null && it.isOne == null && it.name !in valueSigs
            }

    /** The abstract sigs that have one sigs as [children], which stand for enums, except the value sigs. */
    val enumSigs: List<Sig>
        get() =
            world.allReachableUserDefinedSigs.filter {
                it.isAbstract != null && it.name !in valueSigs && children(it.name).isNotEmpty()
            }

    /** The abstract sigs without one sigs as [children], which stand for abstract classes, except the value sigs. */
    val abstractClassSigs: List<Sig>
        get() =
            world.allReachableUserDefinedSigs.filter {
                it.isAbstract != null && it.name !in valueSigs && children(it.name).isEmpty()
            }

    /** The bounds of the value rules: the constant that each function without parameters returns, by function name. */
    val bounds: Map<String, Any>
        get() =
            world.allFunc
                .filter { !it.isPred && it.decls.isEmpty() }
                .mapNotNull { func -> constant(func.body)?.let { func.label.removePrefix("this/") to it } }
                .toMap()

    /**
     * Returns the names of the one sigs that extend an abstract sig.
     *
     * @param parent the name of the abstract sig
     */
    fun children(parent: String): List<String> =
        world.allReachableUserDefinedSigs
            .filterIsInstance<Sig.PrimSig>()
            .filter { it.isOne != null && it.parent?.label == "this/$parent" }
            .map { it.name }

    /**
     * Runs a command of the model and returns its solution.
     *
     * @param label the label of the command, such as the assertion name of a `check`
     */
    fun execute(label: String): A4Solution = execute(world.allCommands.single { it.label == label })

    /**
     * Runs a command with the SAT solver of the Alloy Analyzer and returns its solution.
     *
     * @param command a command of the model
     */
    fun execute(command: Command): A4Solution =
        TranslateAlloyToKodkod.execute_command(A4Reporter.NOP, world.allReachableSigs, command, A4Options())

    companion object {
        /** The default value sigs, which stand for values rather than classes. */
        val VALUE_SIGS = setOf("Text", "Number", "Bool", "Instant")

        /**
         * Reads an Alloy model from a file.
         *
         * @param path the path of the `.als` file
         * @param valueSigs the sigs that stand for values rather than classes
         */
        fun read(
            path: Path,
            valueSigs: Set<String> = VALUE_SIGS
        ): AlloyModel = AlloyModel(CompUtil.parseEverything_fromFile(A4Reporter.NOP, null, path.toString()), valueSigs)

        /**
         * Reads an Alloy model from its source.
         *
         * @param text the source of the model
         * @param valueSigs the sigs that stand for values rather than classes
         */
        fun parse(
            text: String,
            valueSigs: Set<String> = VALUE_SIGS
        ): AlloyModel = AlloyModel(CompUtil.parseEverything_fromString(A4Reporter.NOP, text), valueSigs)

        private fun constant(body: Expr): Any? =
            when (val expr = body.deNOP()) {
                is ExprUnary -> {
                    constant(expr.sub)
                }

                is ExprConstant -> {
                    when (expr.op) {
                        ExprConstant.Op.NUMBER -> expr.num
                        ExprConstant.Op.STRING -> expr.string.removeSurrounding("\"")
                        else -> null
                    }
                }

                else -> {
                    null
                }
            }
    }
}

/** The name of the sig without the module prefix `this/`. */
val Sig.name: String get() = label.removePrefix("this/")

/** The multiplicity keyword of the field: one, lone, some, set, seq, or other. */
val Sig.Field.multiplicity: String
    get() =
        when (val expr = decl().expr) {
            is ExprBinary -> {
                if (expr.op == ExprBinary.Op.ISSEQ_ARROW_LONE) "seq" else "other"
            }

            is ExprUnary -> {
                when (expr.op) {
                    ExprUnary.Op.ONEOF -> "one"
                    ExprUnary.Op.LONEOF -> "lone"
                    ExprUnary.Op.SOMEOF -> "some"
                    ExprUnary.Op.SETOF -> "set"
                    else -> "other"
                }
            }

            else -> {
                "other"
            }
        }

/** The name of the sig that the field refers to. */
val Sig.Field.target: String
    get() {
        val expr = decl().expr
        val target = if (expr is ExprBinary) expr.right else (expr as ExprUnary).sub
        return target.toString().removePrefix("this/")
    }
