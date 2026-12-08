package de.seuhd.codeslop

import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * The single slot that the tasks `test` of all subprojects share, so that only one of them runs its JVMs at a time and
 * their number stays that of `maxParallelForks` (ADR 017).
 */
abstract class TestSlot : BuildService<BuildServiceParameters.None>
