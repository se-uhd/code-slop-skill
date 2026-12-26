package de.seuhd.codeslop

import org.gradle.api.Task
import org.gradle.process.JavaForkOptions

/** Starts the JVMs of this task without the Git configuration and the ignore file of the machine and of the user. */
fun <T> T.withoutGitConfiguration() where T : Task, T : JavaForkOptions {
    // External: https://git-scm.com/docs/gitignore Git reads the ignore file of the user in $XDG_CONFIG_HOME/git/ignore
    // also without a global configuration, so the variable names a build folder without that file. The task sets the
    // variables when it runs, because the configuration cache would otherwise keep the environment of an earlier call
    val variables =
        mapOf(
            "GIT_CONFIG_GLOBAL" to "/dev/null",
            "GIT_CONFIG_NOSYSTEM" to "1",
            "GIT_CONFIG_COUNT" to "0",
            "XDG_CONFIG_HOME" to
                project.layout.buildDirectory
                    .dir("xdg-config-home")
                    .get()
                    .asFile.path
        )
    doFirst {
        val options = this as JavaForkOptions
        options.environment = options.environment - "GIT_CONFIG_PARAMETERS" + variables
    }
}
