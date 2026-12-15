package de.seuhd.codeslop

import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * A single slot that the `test` tasks of all subprojects share, so that only one of them runs its JVMs at a time and
 * the number of test JVMs stays at `maxParallelForks` (ADR 017).
 */
abstract class TestSlot : BuildService<BuildServiceParameters.None>
