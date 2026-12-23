package de.seuhd.codeslop.cli.tests

/**
 * A detector that also reads support files. The tests use a support file, but it does not hold tests, as with a stub
 * script that a test puts on its path or a file that a test imports. `scan-tests` runs only these detectors on a
 * support file, with every profile of its language.
 */
interface SupportDetector : Detector
