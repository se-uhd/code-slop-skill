package de.seuhd.codeslop.cli.mutation.pit

import jdk.jfr.Recording
import java.net.URLClassLoader
import java.nio.file.Path
import java.time.Duration

/** Records what [block] does with the settings of JFR of the task `testReads` and writes the recording to [output]. */
fun recordReads(
    output: Path,
    block: () -> Unit
): Path {
    Recording().use { recording ->
        recording.enable("jdk.ClassLoad").withThreshold(Duration.ZERO).withoutStackTrace()
        recording
            .enable("jdk.FileRead")
            .withThreshold(Duration.ZERO)
            .withoutStackTrace()
            .with("throttle", "off")
        recording.enable("jdk.ProcessStart").withoutStackTrace()
        recording.start()
        block()
        recording.stop()
        recording.dump(output)
    }
    return output
}

/**
 * Loads the class [name] from the class folder [classes] with a class loader of its own, as the JVM of a test does, so
 * that JFR sees a load. JFR records no load of a class that the code gets from `ClassLoader.loadClass`.
 */
fun loadAnew(
    classes: Path,
    name: String
) {
    URLClassLoader(arrayOf(classes.toUri().toURL()), null).use { Class.forName(name, false, it) }
}
