package de.seuhd.codeslop.cli.support

import java.lang.management.ManagementFactory
import java.time.Duration

/**
 * The result of [action] and the CPU time that the current thread spends in it. A test that bounds the work of the code
 * measures this time, because the load of the machine, such as the other JVMs of a parallel build, lengthens the
 * wall-clock time (ADR 010).
 */
fun <T> withCpuTime(action: () -> T): Pair<T, Duration> {
    val threads = ManagementFactory.getThreadMXBean()
    val start = threads.currentThreadCpuTime
    val result = action()
    return result to Duration.ofNanos(threads.currentThreadCpuTime - start)
}
