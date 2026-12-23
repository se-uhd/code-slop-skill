package de.seuhd.codeslop.pitestchangedlinesplugin

import org.pitest.classinfo.ClassName
import org.pitest.coverage.CoverageDatabase
import org.pitest.coverage.TestInfo
import org.pitest.mutationtest.DetectionStatus
import org.pitest.mutationtest.History
import org.pitest.mutationtest.HistoryFactory
import org.pitest.mutationtest.HistoryParams
import org.pitest.mutationtest.MutationResult
import org.pitest.mutationtest.MutationStatusTestPair
import org.pitest.mutationtest.engine.MutationDetails
import org.pitest.mutationtest.engine.MutationIdentifier
import org.pitest.mutationtest.incremental.WriterFactory
import org.pitest.plugin.Feature
import org.pitest.plugin.FeatureParameter
import org.pitest.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectInputFilter
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.PrintWriter
import java.io.Reader
import java.io.Serializable
import java.nio.file.Path
import java.util.Base64
import java.util.Optional
import java.util.logging.Level

private const val NAME = "CHANGEDLINES_HISTORY"
private val FINGERPRINT: FeatureParameter =
    FeatureParameter.named("fingerprint").withDescription("the hash of the files that the class folders leave out")

// ADR-024 a timed-out result or the end of a minion can come from the load of the machine, which the next run may lack
private val REUSED =
    setOf(
        DetectionStatus.KILLED,
        DetectionStatus.SURVIVED,
        DetectionStatus.NO_COVERAGE,
        DetectionStatus.NON_VIABLE
    )
private val ALLOWED =
    ObjectInputFilter.Config.createFilter(
        "de.seuhd.codeslop.pitestchangedlinesplugin.*;org.pitest.**;java.lang.*;java.util.*;!*"
    )
private val LOG = Log.getLogger()

/**
 * Reuses the killed, surviving, uncovered, and invalid results of the run before, which [close] writes. A result
 * applies when the fingerprint of the files outside the class folders is the same, when the class of the mutant did not
 * change, and when no class changed that a test of the class reaches in the [ClassGraph], the tests of both runs
 * included.
 */
class ChangedLinesHistory internal constructor(
    private val fingerprint: String,
    readGraph: () -> ClassGraph,
    private val output: WriterFactory,
    private val input: Reader?
) : History {
    private val graph by lazy(readGraph)
    private var earlier: Earlier? = null
    private var coverage: CoverageDatabase? = null
    private val results = LinkedHashMap<MutationIdentifier, MutationStatusTestPair>()
    private val reusedClasses = HashSet<String>()
    private val changed: Set<String> by lazy {
        val hashes = earlier?.hashes.orEmpty()
        (hashes.keys + graph.hashes.keys).filterTo(HashSet()) { hashes[it] != graph.hashes[it] }
    }

    override fun initialize() {
        earlier = input?.let { Earlier.read(it, fingerprint) }
    }

    override fun processCoverage(coverage: CoverageDatabase) {
        this.coverage = coverage
    }

    override fun analyse(mutations: List<MutationDetails>): List<MutationResult> {
        val reusable =
            mutations
                .map { it.className }
                .distinct()
                .filter(::reusable)
                .toSet()
        reusable.mapTo(reusedClasses) { it.asInternalName() }
        val reused =
            mutations.mapNotNull { mutant ->
                earlier
                    ?.results
                    ?.get(mutant.id)
                    ?.takeIf { it.status in REUSED && mutant.className in reusable }
                    ?.let { MutationResult(mutant, it) }
            }
        if (earlier == null) {
            LOG.log(
                Level.INFO,
                "{0} has no results of a run before for the {1} mutants",
                arrayOf<Any?>(NAME, mutations.size)
            )
        } else {
            LOG.log(
                Level.INFO,
                "{0} reused the result of {1} of {2} mutants from the run before, since which {3} classes changed",
                arrayOf<Any?>(NAME, reused.size, mutations.size, changed.size)
            )
        }
        return reused
    }

    override fun recordResult(result: MutationResult) {
        results[result.details.id] = result.statusTestPair
    }

    // ADR-024 a reused result keeps the tests of the run that found it, so that the next run checks them as well
    override fun close() {
        if (coverage == null) return
        val covering = HashMap<String, HashSet<String>>()
        results.keys.map { it.className }.distinct().forEach { name ->
            val target = name.asInternalName()
            val kept = if (target in reusedClasses) earlier?.covering?.get(target).orEmpty() else emptySet()
            covering[target] = testsOf(name).apply { addAll(kept) }
        }
        Earlier(fingerprint, HashMap(graph.hashes), covering, HashMap(results)).write(output.create())
    }

    private fun testsOf(name: ClassName): HashSet<String> =
        coverage
            ?.getTestsForClass(name)
            .orEmpty()
            .mapTo(HashSet()) { TestInfo.toDefiningClassName().apply(it).asInternalName() }

    // ADR-024 a test of either run that does not reach the class in the graph may run it through a class outside its
    // reach, whose change the graph cannot show
    private fun reusable(name: ClassName): Boolean {
        val target = name.asInternalName()
        val now = testsOf(name)
        val unreached = now.filter { target !in graph.reach(it) }
        if (unreached.isNotEmpty()) {
            LOG.log(
                Level.WARNING,
                "{0}: the tests of {1} ran {2}, which they do not reach in the class graph",
                arrayOf<Any?>(NAME, unreached.sorted(), target)
            )
        }
        return target in graph.hashes &&
            target !in changed &&
            (now + earlier?.covering?.get(target).orEmpty()).all { test ->
                test in graph.hashes &&
                    graph.reach(test).let { target in it && it.none(changed::contains) }
            }
    }

    private class Earlier(
        private val fingerprint: String,
        val hashes: HashMap<String, String>,
        val covering: HashMap<String, HashSet<String>>,
        val results: HashMap<MutationIdentifier, MutationStatusTestPair>
    ) : Serializable {
        fun write(writer: PrintWriter) {
            val bytes = ByteArrayOutputStream()
            ObjectOutputStream(bytes).writeObject(this)
            writer.println(fingerprint)
            writer.println(Base64.getEncoder().encodeToString(bytes.toByteArray()))
        }

        companion object {
            private const val serialVersionUID = 1L

            fun read(
                input: Reader,
                fingerprint: String
            ): Earlier? {
                val lines = input.readLines()
                val before = lines.firstOrNull()
                return if (before == fingerprint) {
                    decode(lines.getOrNull(1).orEmpty())
                } else {
                    LOG.log(
                        Level.INFO,
                        "{0}: no earlier result applies, because the fingerprint {1} of the run before differs " +
                            "from {2}",
                        arrayOf<Any?>(NAME, before, fingerprint)
                    )
                    null
                }
            }

            private fun decode(text: String): Earlier? =
                try {
                    val stream = ObjectInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text)))
                    stream.setObjectInputFilter(ALLOWED)
                    stream.readObject() as? Earlier
                } catch (e: IOException) {
                    unreadable(e)
                } catch (e: IllegalArgumentException) {
                    unreadable(e)
                } catch (e: ClassNotFoundException) {
                    unreadable(e)
                }

            private fun unreadable(cause: Exception): Earlier? {
                LOG.log(
                    Level.WARNING,
                    "{0} could not read the results of the run before: {1}",
                    arrayOf<Any?>(NAME, cause)
                )
                return null
            }
        }
    }
}

/**
 * Creates a [ChangedLinesHistory] for the feature `+CHANGEDLINES_HISTORY(fingerprint[<hash>])`, with the class folders
 * of the class path of the run. PIT uses it only when a run names a history file.
 */
class ChangedLinesHistoryFactory : HistoryFactory {
    override fun description(): String =
        "Reuses the result of a mutant from the run before when nothing that its tests reach changed"

    override fun provides(): Feature =
        Feature
            .named(NAME)
            .withOnByDefault(false)
            .withDescription(description())
            .withParameter(FINGERPRINT)

    override fun makeHistory(
        params: HistoryParams,
        output: WriterFactory,
        input: Optional<Reader>
    ): History {
        val setting = params.featureSettings().getSettingForFeature(NAME)
        val fingerprint =
            requireNotNull(setting?.getString(FINGERPRINT.name())?.orElse(null)) {
                "The feature $NAME must name the fingerprint of the files outside the class folders, as in " +
                    "$NAME(fingerprint[a1])."
            }
        val folders = params.data().classPathElements.map { Path.of(it) }
        return ChangedLinesHistory(fingerprint, { ClassGraph.read(folders) }, output, input.orElse(null))
    }
}
