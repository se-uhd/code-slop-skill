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
     * The classes that contain the token at [at], innermost first, followed by the superclasses of the outermost one.
     * In source order, each class comes before its nested classes.
     */
    fun scope(
        file: SourceFile,
        at: Int
    ): List<KotlinClass> {
        val enclosing = index.classes(file).filter { at in it }.reversed()
        return enclosing + enclosing.lastOrNull()?.let(::supers).orEmpty()
    }

    /** The superclasses of [type] that the repository declares, nearest first. */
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
     * The innermost function in [file] with a body that contains the token at [at], or null. The functions are in
     * source order, so the last one that contains the token is inside the others.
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

    /** The property or constructor parameter [name] of [type], or null. */
    fun member(
        type: KotlinClass,
        name: String
    ): Member? = type.properties.firstOrNull { it.name == name } ?: type.parameters.firstOrNull { it.name == name }

    private companion object {
        const val MAX_DEPTH = 8
    }
}
