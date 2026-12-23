package de.seuhd.codeslop.cli.tests.detectors.kotlin

import de.seuhd.codeslop.cli.lang.Chain
import de.seuhd.codeslop.cli.lang.DeclaredFunction
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.enclosings
import de.seuhd.codeslop.cli.lang.inside
import de.seuhd.codeslop.cli.lang.statementEnd
import de.seuhd.codeslop.cli.lang.word

internal enum class Kind { COMPONENT, DATABASE, REQUEST }

internal data class Origin(
    private val kind: Kind
) {
    companion object {
        val COMPONENT = Origin(Kind.COMPONENT)
        val REQUEST = Origin(Kind.REQUEST)
    }
}

internal enum class Mode { VALUE, EFFECT }

internal class Origins(
    private val index: KotlinIndex
) {
    val scopes = Scopes(index)
    private val memo = mutableMapOf<Triple<String, IntRange, Mode>, Set<Origin>>()
    private val open = mutableMapOf<Triple<String, IntRange, Mode>, Visit>()
    private val stack = ArrayDeque<Visit>()
    private val path = ArrayDeque<Visit>()
    private val values = mutableMapOf<String, Values>()
    private var visits = 0

    private class Visit(
        val key: Triple<String, IntRange, Mode>,
        val number: Int
    ) {
        var low = number
    }

    fun value(
        file: SourceFile,
        range: IntRange
    ): Set<Origin> = of(file, range, Mode.VALUE)

    fun effect(
        file: SourceFile,
        range: IntRange
    ): Set<Origin> = of(file, range, Mode.EFFECT)

    // External: https://doi.org/10.1137/0201010 the strongly connected components of Tarjan's depth-first search, in
    // time linear in the calls. Each visit keeps its number and the least number of an open visit that it reaches. It
    // returns its origins to its caller, so the first visit of a cycle gathers the origins of each part of the cycle
    private fun of(
        file: SourceFile,
        range: IntRange,
        mode: Mode
    ): Set<Origin> {
        val key = Triple(file.path, range, mode)
        val reached = open[key]
        if (reached != null) path.last().low = minOf(path.last().low, reached.number)
        return if (reached != null) emptySet() else memo[key] ?: enter(file, range, key)
    }

    private fun enter(
        file: SourceFile,
        range: IntRange,
        key: Triple<String, IntRange, Mode>
    ): Set<Origin> {
        val visit = Visit(key, visits++)
        open[key] = visit
        stack.addLast(visit)
        path.addLast(visit)
        val mode = key.third
        val tokens = file.tokens
        val starts =
            starts(file, range).filter {
                mode == Mode.EFFECT ||
                    tokens.enclosings(it).none { e ->
                        e in range
                    }
            }
        val found = starts.flatMap { chain(file, it, mode) }.toSet()
        path.removeLast()
        path.lastOrNull()?.let { it.low = minOf(it.low, visit.low) }
        if (visit.low == visit.number) {
            do {
                val member = stack.removeLast()
                memo[member.key] = found
                open -= member.key
            } while (member !== visit)
        }
        return found
    }

    fun starts(
        file: SourceFile,
        range: IntRange
    ): List<Int> {
        val tokens = file.tokens
        return range.filter { index ->
            tokens.word(index) != null && Chain.starts(tokens, index) && tokens[index].text !in KEYWORDS &&
                !tokens.isWord(index - 1, *DECLARING) && !tokens.isSymbol(index + 1, "=") &&
                !tokens.isSymbol(index - 1, "@")
        }
    }

    private fun chain(
        file: SourceFile,
        start: Int,
        mode: Mode
    ): Set<Origin> {
        val tokens = file.tokens
        val chain = Chain.at(tokens, start)!!
        val links = chain.links.dropWhile { it.name in CURRENT && chain.links.size > 1 }
        val requests = chain.links.any { it.called && it.name in REQUEST_LINKS }
        val first = links.first()
        val parts =
            if (mode == Mode.VALUE) {
                chain.links.flatMap { link ->
                    chain.arguments(link) +
                        listOfNotNull(link.lambda?.let { tokens.inside(it) })
                }
            } else {
                emptyList()
            }
        val request = listOfNotNull(Origin.REQUEST.takeIf { requests })
        return buildSet {
            addAll(name(file, first, links.size > 1, mode))
            parts.flatMapTo(this) { of(file, it, mode) }
            addAll(request)
        }
    }

    private fun name(
        file: SourceFile,
        link: Chain.Link,
        accessed: Boolean,
        mode: Mode
    ): Set<Origin> {
        val at = link.index
        val scope = scopes.scope(file, at)
        if (link.called) called(file, link, scope, mode)?.let { return it }
        val body = scopes.function(file, at)?.let { scopes.body(file, it) } ?: IntRange.EMPTY
        val known = values.getOrPut(file.path) { Values(file) }
        val locals = known.of(body, link.name, at, link.called)
        val member = scope.firstNotNullOfOrNull { type -> scopes.member(type, link.name)?.let { type to it } }
        val value = mode == Mode.VALUE
        return when {
            locals.isNotEmpty() -> {
                if (value) locals.flatMap { of(file, it, mode) }.toSet() else emptySet()
            }

            member != null -> {
                val stored = if (value) known.stored(body, link.name, at) else emptyList()
                member(member.first, member.second, accessed, mode) + stored.flatMap { of(file, it, mode) }
            }

            else -> {
                imported(file, link.name, accessed || link.called)
            }
        }
    }

    private fun called(
        file: SourceFile,
        link: Chain.Link,
        scope: List<KotlinClass>,
        mode: Mode
    ): Set<Origin>? {
        val helper =
            scope.firstNotNullOfOrNull { type ->
                type.functions.firstOrNull { it.name == link.name }?.let { type.file to it }
            }
        val owned = helper ?: scopes.topLevel(file, link.name)?.let { file to it }
        return owned?.let { (owner, function) -> of(owner, function, mode) }
    }

    private fun of(
        file: SourceFile,
        function: DeclaredFunction,
        mode: Mode
    ): Set<Origin> {
        val tokens = file.tokens
        val body = scopes.body(file, function)
        val block = tokens.isSymbol(body.first, "{")
        return if (mode == Mode.VALUE && block) {
            body
                .filter { tokens.isWord(it, "return") && tokens.line(it + 1) == tokens.line(it) }
                .flatMap { of(file, (it + 1)..tokens.statementEnd(it + 1, body.last), mode) }
                .toSet()
        } else {
            of(file, body, mode)
        }
    }

    private fun member(
        type: KotlinClass,
        member: Member,
        accessed: Boolean,
        mode: Mode
    ): Set<Origin> {
        val simple = member.type?.substringAfterLast('.')
        val declared = member.type?.let { index.declaring(type.file, it) }
        val bean = accessed && (member in type.parameters || member.annotations.any { it in BEANS })
        val component = simple == CONTEXT || (declared != null && index.production(declared))
        val request = simple in CLIENT_TYPES || (declared != null && index.sendsRequests(declared))
        return buildSet {
            if (bean && simple in DATABASE_TYPES) add(Origin(Kind.DATABASE))
            if (bean && component) add(Origin.COMPONENT)
            if (request) add(Origin.REQUEST)
            member.initializer?.takeIf { mode == Mode.VALUE }?.let { addAll(of(type.file, it, mode)) }
        }
    }

    private fun imported(
        file: SourceFile,
        name: String,
        used: Boolean
    ): Set<Origin> {
        val qualified = index.qualify(file, name)
        val declared = index.declaring(qualified)
        return buildSet {
            if (used && (qualified == DRIVER_MANAGER || name in DATABASE_TYPES)) add(Origin(Kind.DATABASE))
            val requests = declared != null && declared != file.path && index.sendsRequests(declared)
            if (name in CLIENT_TYPES || requests) add(Origin.REQUEST)
        }
    }

    companion object {
        private const val DRIVER_MANAGER = "java.sql.DriverManager"
        private val CURRENT = setOf("this", "super")
        private val DECLARING = arrayOf("val", "var", "fun", "class", "object", "interface", "package", "import")
        private val KEYWORDS =
            setOf(
                "val",
                "var",
                "fun",
                "if",
                "else",
                "when",
                "for",
                "while",
                "do",
                "try",
                "catch",
                "finally",
                "return",
                "throw",
                "is",
                "in",
                "as",
                "true",
                "false",
                "null",
                "object",
                "class",
                "interface",
                "break",
                "continue",
                "package",
                "import"
            )

        private val BEANS =
            setOf("Autowired", "Inject", "Resource", "PersistenceContext", "MockitoSpyBean", "SpyBean", "SpykBean")

        private const val CONTEXT = "ApplicationContext"

        private val DATABASE_TYPES =
            setOf(
                "DataSource",
                "JdbcTemplate",
                "NamedParameterJdbcTemplate",
                "JdbcOperations",
                "JdbcClient",
                "Connection",
                "EntityManager",
                "EntityManagerFactory",
                "DSLContext",
                "MongoTemplate",
                "ReactiveMongoTemplate",
                "MongoClient",
                "MongoDatabase",
                "MongoCollection",
                "RedisTemplate",
                "StringRedisTemplate",
                "ReactiveRedisTemplate",
                "CassandraTemplate",
                "CqlSession",
                "ElasticsearchOperations",
                "ElasticsearchTemplate",
                "Neo4jTemplate",
                "Neo4jClient",
                "R2dbcEntityTemplate",
                "DatabaseClient",
                "CouchbaseTemplate"
            )

        private val CLIENT_TYPES =
            setOf(
                "RestTestClient",
                "WebTestClient",
                "TestRestTemplate",
                "RestTemplate",
                "RestClient",
                "WebClient",
                "MockMvc",
                "MockMvcTester",
                "HttpClient",
                "OkHttpClient"
            )

        private val REQUEST_LINKS =
            setOf(
                "exchange",
                "perform",
                "retrieve",
                "getForEntity",
                "getForObject",
                "postForEntity",
                "postForObject",
                "postForLocation",
                "patchForObject",
                "exchangeToMono",
                "exchangeToFlux"
            )
    }
}
