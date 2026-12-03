package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Path

/**
 * The functions of the tests that a test file declares or loads, and which of them check a result. A count of the
 * checks of a test file puts each call in place of the checks of the body that it calls.
 */
class TestFunctionsTest {
    private val helper =
        $$"""
        load stubs
        # Checks the output of run.
        output_has() {
            text=$(say "$@") || return 1
            [[ $output == *"$text"* ]] || return 1
        }
        in_test_container() {
            [[ -f /.dockerenv ]]
        }
        has_both() {
            output_has "$1"
            output_has "$2"
        }
        say() {
            printf '%s\n' "$*"
        }
        """.trimIndent()

    private val files =
        mapOf(
            "tests/helper.bash" to helper,
            "tests/stubs.bash" to "stub_curl() {\n    [ -n \"$1\" ]\n}\n",
            "lib/common.sh" to "fail_unless() {\n    [[ -n $1 ]]\n}\n",
            "tests/generated.bash" to "# @generated\nchecked() {\n    [[ -n $1 ]]\n}\n"
        )

    private fun functions(extra: Map<String, String> = emptyMap()): TestFunctions {
        val all = files + extra
        return TestFunctions(TestFiles(Path.of("/nonexistent"), Config.EMPTY), { all.keys.toList() }, all::get)
    }

    private fun test(text: String) = SourceFile("tests/deploy.bats", Languages.byId("shell")!!, text)

    private val brackets = Regex("""(?m)^[ \t]*\[\[?[ \t]""")

    private fun checks(source: SourceFile): List<Int> = brackets.findAll(source.code).map { it.range.first }.toList()

    @Test
    fun `loads the files of the tests through other loaded files, without production, generated, or unread files`() {
        val test = test("load helper\nsource ../lib/common.sh\nload generated\nload missing\n")
        val functions = functions()

        assertThat(functions.loaded(test)).containsExactly("tests/helper.bash", "tests/generated.bash")
        assertThat(functions.files(test).map { it.path })
            .containsExactly("tests/deploy.bats", "tests/helper.bash", "tests/stubs.bash")
    }

    @Test
    fun `takes a function as checking when its body checks, or when it calls such a function`() {
        val test = test("load helper\nlocal_check() {\n    has_both a b\n}\nprinter() {\n    say a\n}\n")

        val checking = functions().checking(test) { source, function -> checks(source).any { it in function.body } }

        assertThat(checking)
            .containsExactlyInAnyOrder("output_has", "in_test_container", "has_both", "local_check", "stub_curl")
    }

    @Test
    fun `counts each call as the checks of the body that it calls, and the body of a called function once`() {
        val inline =
            $$"""
            @test "greets" {
                run greet
                [[ $output == *hello* ]]
                [[ $output == *world* ]]
            }
            """.trimIndent()
        val helpers =
            """
            load helper
            @test "greets" {
                run greet
                output_has hello
                output_has world
            }
            """.trimIndent()
        val nested = "load helper\n@test \"greets\" {\n    run greet\n    has_both hello world\n}\n"

        val counts = listOf(inline, helpers, nested).map { functions().count(test(it), ::checks) }

        assertThat(counts).containsOnly(2)
    }

    @Test
    fun `counts a function of the test file that the file calls through its calls, and one that it never calls`() {
        val own =
            """
            in_container() {
                [[ -f /.dockerenv ]]
            }
            setup() {
                [[ -d /tmp ]]
            }
            @test "a" {
                in_container || skip "outside a container"
            }
            @test "b" {
                in_container || skip "outside a container"
            }
            """.trimIndent()
        val moved = own.replace("in_container", "in_test_container").replaceBefore("setup()", "load helper\n")

        assertThat(functions().count(test(own), ::checks)).isEqualTo(3)
        assertThat(functions().count(test(moved), ::checks)).isEqualTo(3)
    }

    @Test
    fun `counts a body of an expression from its start, and a recursive call nothing, as in a test of Kotlin`() {
        val text =
            """
            class CartTest {
                fun check(total: Int) = assertThat(total).isEqualTo(3)
                fun both() = check(1)
                fun total() {
                    both()
                    check(2)
                }
                fun recursive() {
                    assertThat(recursive()).isEqualTo(1)
                }
            }
            """.trimIndent()
        val file = SourceFile("src/test/kotlin/CartTest.kt", Languages.byId("kotlin")!!, text)
        val asserts = Regex("""\bassertThat\(""")

        val count = functions().count(file) { source -> asserts.findAll(source.code).map { it.range.first }.toList() }

        assertThat(count).isEqualTo(3)
    }

    @Test
    fun `loads no test file, no stub script, and no file of another extension, also for a source of any file`() {
        val more = mapOf("tests/other.bats" to "@test \"x\" {\n  true\n}\n", "tests/notes.txt" to "x\n")

        val loaded = functions(more).loaded(test($$"source \"$1\"\n"))

        assertThat(loaded).containsExactly("tests/helper.bash", "tests/stubs.bash", "tests/generated.bash")
    }

    @Test
    fun `counts nothing for a call in a cycle, and a call that is a check itself as its body, at least once`() {
        val cycle = "ping() {\n    pong\n    [[ -n x ]]\n}\npong() {\n    ping\n}\n@test \"a\" {\n    ping\n}\n"
        val ok = "assert_ok() {\n    [[ -n x ]]\n    [[ -n y ]]\n}\n"
        val own = mapOf("tests/own.bash" to "${ok}assert_none() {\n    true\n}\n")
        val asserts = Regex("""\bassert_\w+""")

        val calls =
            functions(own).count(test("load own\nassert_ok\nassert_none\n")) { source ->
                checks(source) + asserts.findAll(source.code).map { it.range.first }
            }

        assertThat(functions().count(test(cycle), ::checks)).isEqualTo(1)
        assertThat(calls).isEqualTo(3)
    }
}
