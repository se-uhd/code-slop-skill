package de.seuhd.codeslop.cli

import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(run(args.toList()))
}

/** Runs the subcommand in [args] and returns its exit code. */
fun run(args: List<String>): Int {
    val version = object {}.javaClass.`package`?.implementationVersion ?: "development"
    when (args.firstOrNull()) {
        "--version" -> println("code-slop $version")
        else -> {
            System.err.println("Usage: code-slop <command> [options]")
            return 1
        }
    }
    return 0
}
