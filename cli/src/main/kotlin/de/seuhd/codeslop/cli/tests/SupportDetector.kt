package de.seuhd.codeslop.cli.tests

/**
 * A detector that also reads the support files of the tests. The tests use such a file, and it holds no test, such as
 * a stub script that a test puts on its path or a file that a test imports. The scanner runs only such detectors on a
 * support file, with each profile of its language.
 */
interface SupportDetector : Detector
