package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** `production-logic-in-test` for a limit constant that a Go test reads, which `scan-tests` reports as a warning. */
class GoBoundaryConstantTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        text: String,
        production: Map<String, String> = LIMITS,
        path: String = "server/room_test.go",
        config: Config = Config.EMPTY
    ) = RepositoryScan(root, config).candidates(RULE, path, text.trimIndent(), production)

    @Test
    fun `finds the limit constants of the package where they supply a boundary value`() {
        val text =
            """
            package server

            func TestRoom(t *testing.T) {
            	long := strings.Repeat("x", maxRoomNameRunes+1)
            	if err := rename(strings.Repeat("x", maxRoomNameRunes)); err != nil {
            		t.Fatal(err)
            	}
            	for i := range maxRooms {
            		add(i)
            	}
            	if len(rooms()) != maxRooms || len(long[:maxRoomNameRunes]) == 0 {
            		t.Errorf("%d rooms, want %d", len(rooms()), maxRooms)
            	}
            	cases := []config{{name: "x", limit: maxRooms}}
            }
            """

        assertThat(lines(text)).containsExactly(4, 5, 8, 11, 11, 14)
    }

    @Test
    fun `finds an argument of an action only when a check follows, and none in the expected value of a check`() {
        val text =
            """
            package server

            func TestRoom(t *testing.T) {
            	clock.advance(waitSeconds)
            	clock.advance(waitSeconds)
            	if !expired() {
            		t.Error("the room is still open")
            	}
            	if got := message(); got != fmt.Sprintf(texts.TooLong, maxRoomNameRunes) {
            		t.Errorf("the message is %q, want %d and %d", got, maxRoomNameRunes, maxRoomNameRunes+1)
            	}
            	if got := message(); got == tooLong(limits(maxRoomNameRunes)) {
            		t.Logf("%d", maxRooms-1)
            	}
            	assert.Equal(t, tooLong(maxRoomNameRunes), message())
            	assert.Equal(t, maxRooms, len(rooms()))
            	require.Len(t, rooms(), maxRooms)
            	clock.advance(waitSeconds)
            }

            func TestFatal(t *testing.T) {
            	fill(maxRooms)
            	if !full() {
            		t.Fatal("a place is left")
            	}
            }
            """

        assertThat(lines(text)).containsExactly(5, 16, 17, 22)
    }

    @Test
    fun `finds an argument of a function literal that the test calls at once`() {
        val text = "package server\n\nfunc TestRoom(t *testing.T) {\n\tfunc(count int) { fill(count) }(maxRooms)\n}\n"

        assertThat(lines(text)).containsExactly(4)
    }

    @Test
    fun `leaves out the arguments of the message of a testify assertion`() {
        val text =
            """
            package server

            import "github.com/stretchr/testify/assert"

            func TestRoom(t *testing.T) {
            	assert.Equalf(t, 3, count(), "max %d", maxRooms)
            	assert.True(t, open(), "max %d", maxRooms+1)
            	assert.InDelta(t, 3, count(), 0.1, tooLong(maxRooms))
            	assert.Lenf(t, rooms(), maxRooms, "max %d", maxRooms)
            	want := fmt.Sprintf("at most %d", maxRooms)
            }
            """

        assertThat(lines(text)).containsExactly(9, 10)
    }

    @Test
    fun `finds an argument of a method of the test suite, and one after a function type`() {
        val text =
            """
            package server

            import "github.com/stretchr/testify/suite"

            type RoomSuite struct{ suite.Suite }

            func (s *RoomSuite) fill(name string, kind string, count int) error { return nil }

            func (s *RoomSuite) TestRoom() {
            	s.NoError(s.fill("a", "b", maxRooms))
            	s.NoError(s.fillInOtherFile("a", "b", maxRooms))
            	s.Equal(3, count(), "max %d", maxRooms)
            	var stop func() error
            	fill(maxRooms)
            	check(s)
            	var next func() = wrap(maxRooms)
            	switch any(next).(type) {
            	case func():
            		fill(maxRooms)
            		check(s)
            	}
            }
            """

        assertThat(lines(text)).containsExactly(10, 11, 14, 16, 19)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "func TestX(t *testing.T) { maxRooms, err := read(); use(maxRooms + 1, err) }",
            "func TestX(t *testing.T) { err, maxRooms := read(); use(maxRooms + 1, err) }",
            "func TestX(t *testing.T) { var err, maxRooms = read(); use(maxRooms + 1, err) }",
            "const maxRooms = 2; var a = maxRooms + 1",
            "const ( a = 1; maxRooms = 2 ); var b = maxRooms + 1",
            "var ( a, maxRooms = read(); b = f(c) ); var d = maxRooms + 1",
            "func help(name string, maxRooms int) int { return maxRooms + 1 }",
            "func (maxRooms count) help() int { return maxRooms + 1 }",
            "var help = func(maxRooms int) int { return maxRooms + 1 }",
            "func help() (maxRooms int) { maxRooms = maxRooms + 1; return }"
        ]
    )
    fun `leaves out a name that the test file declares in a list, as a parameter, or as a constant`(line: String) {
        assertThat(lines("package server\n\n$line\n")).isEmpty()
        assertThat(lines("package server\n\n${line.replace("maxRooms", "count")}\nvar b = maxRooms + 1\n"))
            .containsExactly(4)
    }

    @ParameterizedTest
    @ValueSource(strings = ["len(\"ab\")", "sizes[0]", "[]int{1}"])
    fun `leaves out a name that a group declares below a value with a closing bracket`(value: String) {
        assertThat(lines("package server\n\nvar (\na = $value\nmaxRooms = 2\n)\nvar b = maxRooms + 1\n")).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "sizes = []int{\n1,\nmaxRooms + 1,\n}",
            "size = 1 +\n2 +\nmaxRooms + 1",
            "cases = []struct {\na, b int\nmaxRooms int }{{1, 2, maxRooms + 1}}"
        ]
    )
    fun `finds a limit on a line of its own in a value of a group`(value: String) {
        assertThat(lines("package server\n\nvar (\n$value\n)\n")).containsExactly(6)
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads a file with 20,000 tests in linear time`() {
        val tests =
            (1..20_000).joinToString("\n") {
                "func Test$it(t *testing.T) { set(wrap(maxRooms)); use(maxRooms); check(t) }"
            }

        val [found, time] = withCpuTime { lines("package server\n\n$tests\n") }

        assertThat(found).hasSize(20_000)
        assertThat(time).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    @Test
    fun `reads the constants of an imported package of the repository, also under an alias and in a nested module`() {
        val production =
            mapOf(
                "go.mod" to "module example.org/shop\n\ngo 1.27\n",
                "server/room.go" to "package server\n\nconst MaxRooms = 3\n",
                "shop.go" to "package shop\n\nconst MaxShops = 3\n",
                "server/protocol/protocol.go" to "package protocol\n\nconst MaxMessageBytes = 9\n",
                "tools/go.mod" to "// The module of the tools.\nmodule \"example.org/shop/tools\"\n",
                "tools/lint/lint.go" to "package lint\n\nconst MaxLines = 9\n"
            )
        val text =
            """
            package server_test

            import (
            	"example.org/shop"
            	wire "example.org/shop/server/protocol"
            	"example.org/shop/tools/lint"
            	"example.org/shopserver/protocol"
            )

            var a = shop.MaxShops + 1
            var b = wire.MaxMessageBytes + 1
            var c = lint.MaxLines + 1
            var d = protocol.MaxMessageBytes + 1
            var e = cfg.wire.MaxMessageBytes + 1
            var f = server.MaxRooms + 1
            """

        assertThat(lines(text, production)).containsExactly(10, 11, 12)
    }

    @Test
    fun `takes a bare name only in the package that declares the constant`() {
        val bare = "import \"testing\"\n\nvar long = maxRooms + 1\n"

        assertThat(lines("package server\n\n$bare")).containsExactly(5)
        assertThat(lines("package server_test\n\n$bare")).isEmpty()
        assertThat(lines("package client\n\n$bare", path = "client/room_test.go")).isEmpty()
    }

    @Test
    fun `leaves out a constant of a test, a variable, a text, an enumeration, and a constant in a function`() {
        val production =
            mapOf(
                "server/room.go" to
                    """
                    package server

                    const maxText = "rooms"
                    const minBeds, maxBeds int = 1, 4

                    var maxGuests = 3

                    const (
                    	limitOK limit = iota
                    	limitBusy

                    	maxSize = 1 << 4; maxSide = 2
                    	secondsMin = 60 *
                    		maxSide
                    )

                    func open() { const maxDoors = 2 }
                    """.trimIndent(),
                "server/fixture_test.go" to "package server\n\nconst maxFixtures = 3\n"
            )
        val text =
            """
            package server

            var a = maxText + 1
            var b = minBeds - 1
            var c = maxBeds + 1
            var d = maxGuests + 1
            var e = limitOK + 1
            var f = limitBusy + 1
            var g = maxSize + 1
            var h = maxSide + 1
            var i = secondsMin + 1
            var j = maxDoors + 1
            var k = maxFixtures + 1
            """

        assertThat(lines(text, production)).containsExactly(4, 5, 9, 10, 11)
    }

    @Test
    fun `leaves out a field, a key, and a name that the test declares`() {
        val text =
            """
            package server

            type limits struct {
            	maxRooms int
            }

            func TestRoom(t *testing.T) {
            	l := limits{maxRooms: 3}
            	c := config{name: "x", maxRooms: 3}
            	use(l.maxRooms+1, c.maxRooms+1)
            	switch n {
            	case maxRooms:
            		t.Fatal("too many")
            	}
            	rest := names[maxRooms:]
            }

            func TestLocal(t *testing.T) {
            	waitSeconds := 3
            	clock.advance(waitSeconds + 1)
            }
            """

        assertThat(lines(text)).containsExactly(12, 15)
    }

    @Test
    fun `adds the prefixes of the rule to the limit names`() {
        val production = mapOf("server/room.go" to "package server\n\nconst roomCap = 3\n")
        val text = "package server\n\nvar over = roomCap + 1\n"
        val config = Config(mapOf("rules" to mapOf("neverfail-test" to mapOf("prefixes" to listOf("roomC")))))

        assertThat(lines(text, production)).isEmpty()
        assertThat(lines(text, production, config = config)).containsExactly(3)
    }

    @Test
    fun `scan-tests passes and prints the warning only with --warnings`() {
        val repository = Repository(root.resolve("repo"))
        repository.write("server/room.go", LIMITS.getValue("server/room.go"))
        repository.write("server/room_test.go", "package server\n\nvar long = maxRooms + 1\n")
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val command = ScanTestsCommand(repository.root, Config.EMPTY, PrintStream(out), PrintStream(err))

        val plain = command.scan(emptyList(), warnings = false)
        val plainRows = OutputRows.placesAndKinds(out.toString())
        val warned = command.scan(emptyList(), warnings = true)

        assertThat(listOf(plain, warned)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(plainRows).isEmpty()
        assertThat(OutputRows.placesAndKinds(out.toString())).containsExactly("server/room_test.go:3" to RULE)
        assertThat(err.toString()).isEmpty()
    }

    private companion object {
        const val RULE = "production-logic-in-test"
        const val LINEAR_SECONDS = 10L
        val LIMITS =
            mapOf(
                "server/room.go" to
                    "package server\n\nconst (\n\tmaxRoomNameRunes = 80\n\tmaxRooms         = 5\n" +
                    "\twaitSeconds      = 30\n)\n"
            )
    }
}
