package de.seuhd.codeslop.cli.support

/** The time limit of each test of a class that runs the push check, so that a loop of `Coverage` fails the test. */
const val PUSH_CHECK_SECONDS = 60L

/**
 * The wall-clock limit of a test of the running time, which only ends a hang. The test bounds the CPU time of its
 * thread ([withCpuTime]) or the number of processes that the code starts ([withProcessStarts]), which the load of the
 * machine cannot change.
 */
const val HANG_SECONDS = 120L
