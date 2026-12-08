package de.seuhd.codeslop.cli.tests.detectors.shell

import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.jq.JqCall
import de.seuhd.codeslop.cli.lang.jq.JqCalls
import de.seuhd.codeslop.cli.lang.jq.JqProgram
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import de.seuhd.codeslop.cli.tests.ScanContext

/**
 * The link from a test file to the functions of the production modules of jq that its calls of jq run. A filter loads
 * a module with `include` or `import`, and the module is `NAME.jq` or `NAME/NAME.jq` in a directory of `-L`, with each
 * expansion as a name, as [LoadPaths.anywhere] decides, such as `lib/mac-report.jq` for
 * `jq -L "$ROOT/lib" 'include "mac-report"; report'`. Without
 * `-L`, the module can be in any directory. A name of the filter that the module defines is a call of the module.
 */
object JqModules {
    /** The [function] of the production module at [path] that a call of jq runs, at [offset] in the test file. */
    data class ModuleCall(
        val path: String,
        val function: String,
        val offset: Int
    )

    /** The calls of the functions of production modules in [file]. */
    fun of(
        file: SourceFile,
        context: ScanContext
    ): List<ModuleCall> {
        val modules =
            context.shared("jq-modules") {
                context.production(JQ).associate { it.path to JqProgram(it).names.toSet() }
            }
        return if (modules.isEmpty()) emptyList() else JqCalls.of(file).flatMap { calls(it, modules) }
    }

    private fun calls(
        call: JqCall,
        modules: Map<String, Set<String>>
    ): List<ModuleCall> {
        val program = call.program
        val loaded =
            program.loads.mapNotNull { load ->
                path(load.path, call.libraries, modules.keys)?.let { load to it }
            }
        return program.calls.mapNotNull { used ->
            loaded
                .firstOrNull { (load, path) -> load.alias == used.alias && used.name in modules.getValue(path) }
                ?.let { (_, path) -> ModuleCall(path, used.name, used.offset) }
        }
    }

    private fun path(
        name: String,
        libraries: List<String>,
        paths: Set<String>
    ): String? {
        val files = listOf("$name.jq", "$name/${name.substringAfterLast('/')}.jq")
        val patterns =
            libraries.ifEmpty { listOf("") }.flatMap { dir ->
                files.map { ShellLanguage.anywhere("$dir/$it".filterNot { c -> c == '"' || c == '\'' }) }
            }
        return paths.sorted().firstOrNull { path -> patterns.any { it.matches(path) } }
    }

    private const val JQ = "jq"
}
