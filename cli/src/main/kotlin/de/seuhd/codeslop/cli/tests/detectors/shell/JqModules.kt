package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.jq.JqCall
import de.seuhd.codeslop.cli.lang.jq.JqCalls
import de.seuhd.codeslop.cli.lang.jq.JqProgram
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellWord
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * Finds the functions of production jq modules that the jq calls of a test file run. A filter loads a module with
 * `include` or `import` from `NAME.jq` or `NAME/NAME.jq` in a `-L` directory, such as `lib/mac-report.jq` for
 * `jq -L "$ROOT/lib" 'include "mac-report"; report'`. [ShellLanguage.sourcePattern] resolves the directory as it
 * resolves a `source` path, once for each test directory that loads the file. Without `-L`, the module can be in any
 * directory. A name in the filter that the module defines is a call of the module.
 */
object JqModules {
    /** The [function] of the production module at [path] that a jq call runs, at [offset] in the test file. */
    data class ModuleCall(
        val path: String,
        val function: String,
        val offset: Int
    )

    /** The calls in [file] that run a function of a production jq module. */
    fun of(
        file: SourceFile,
        context: ScanContext
    ): List<ModuleCall> {
        val modules =
            context.shared("jq-modules") {
                context.production(JQ).associate { it.path to JqProgram(it).names.toSet() }
            }
        val directory = LoadPaths.directory(file.path)
        val testDirectories = context.functions.testDirectories(file)
        return if (modules.isEmpty()) {
            emptyList()
        } else {
            JqCalls
                .of(file)
                .flatMap { call -> testDirectories.flatMap { calls(call, modules, directory, it) } }
                .distinct()
        }
    }

    private fun calls(
        call: JqCall,
        modules: Map<String, Set<String>>,
        directory: String,
        testDirectory: String
    ): List<ModuleCall> {
        val program = call.program
        val loaded =
            program.loads.mapNotNull { load ->
                path(load.path, call.libraries, modules.keys, directory, testDirectory)?.let { load to it }
            }
        return program.calls.mapNotNull { used ->
            loaded
                .firstOrNull { [load, path] -> load.alias == used.alias && used.name in modules.getValue(path) }
                ?.let { [_, path] -> ModuleCall(path, used.name, used.offset) }
        }
    }

    private fun path(
        name: String,
        libraries: List<ShellWord>,
        paths: Set<String>,
        directory: String,
        testDirectory: String
    ): String? {
        val files = listOf("$name.jq", "$name/${name.substringAfterLast('/')}.jq")
        val patterns =
            libraries.ifEmpty { listOf(null) }.flatMap { library ->
                files.mapNotNull { file -> ShellLanguage.sourcePattern(library, directory, testDirectory, "/$file") }
            }
        return paths.sorted().firstOrNull { path -> patterns.any { it.matches(path) } }
    }

    private const val JQ = "jq"
}
