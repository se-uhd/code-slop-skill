package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.SourceFile

internal class Scopes(
    private val index: KotlinIndex
) {
    private val known = mutableMapOf<KotlinClass, List<KotlinClass>>()

    /** The tokens of the body of [function] in [file]. */
    fun body(
        file: SourceFile,
        function: DeclaredFunction
    ): IntRange {
        val tokens = file.tokens
        return tokens.indexAt(function.body.first) until tokens.indexAt(function.body.last + 1)
    }

    /**
     * The classes around the token at [at], from the innermost one outward, and the superclasses of the outermost. The
     * order of the code puts each class before the classes inside it.
     */
    fun scope(
        file: SourceFile,
        at: Int
    ): List<KotlinClass> {
        val enclosing = index.classes(file).filter { at in it }.reversed()
        return enclosing + enclosing.lastOrNull()?.let(::supers).orEmpty()
    }

    /** The superclasses of [type] that the repository declares, from the nearest one. */
    fun supers(type: KotlinClass): List<KotlinClass> =
        known.getOrPut(type) { generateSequence(superOf(type)) { superOf(it) }.take(MAX_DEPTH).toList() }

    private fun superOf(type: KotlinClass): KotlinClass? {
        val name = type.superclass ?: return null
        val file = index.declaring(type.file, name)?.let { index.file(it) }
        return file?.let { declaring ->
            index.classes(declaring).firstOrNull { it.name == name.substringAfterLast('.') }
        }
    }

    /**
     * The innermost function of [file] whose body holds the token at [at], or null. The functions are in the order of
     * the code, so the last one that holds the token lies inside the others.
     */
    fun function(
        file: SourceFile,
        at: Int
    ): DeclaredFunction? {
        val offset = file.tokens[at].start
        return index.functions(file).lastOrNull { offset in it.body }
    }

    /** The function [name] of [file] outside its classes, or null. */
    fun topLevel(
        file: SourceFile,
        name: String
    ): DeclaredFunction? =
        index.functions(file).firstOrNull { function ->
            function.name == name && index.classes(file).none { file.tokens.indexAt(function.offset) in it }
        }

    /** The property or the parameter of the constructor of [type] named [name], or null. */
    fun member(
        type: KotlinClass,
        name: String
    ): Member? = type.properties.firstOrNull { it.name == name } ?: type.parameters.firstOrNull { it.name == name }

    private companion object {
        const val MAX_DEPTH = 8
    }
}
