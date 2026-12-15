package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.FileWriters.Write
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** The one table of the commands that write the files that their operands name, for the guard (ADR 016). */
class FileWritersTest {
    private fun written(line: String): List<Write> = FileWriters.written(line.split(' '))

    private fun command(line: String) = ShellLine.Command(line.split(' '), null, null, ShellFiles({ null }))

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cp src run.sh", "mv src run.sh", "install src run.sh", "rsync -a src run.sh", "/usr/bin/ditto src run.sh"
        ]
    )
    fun `gives the target of a copy the text of its one source`(line: String) {
        assertThat(written(line)).containsExactly(Write("run.sh", "src"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cp src tools/", "cp -t tools src", "cp -ttools src", "cp -rt tools src", "cp --target-directory=tools src",
            "cp --target-directory tools src", "cp --target tools src", "mv lib/src tools/",
            "install -m 755 src tools/", "install -Dm 755 -t tools src", "rsync -a src tools/", "ditto src tools/"
        ]
    )
    fun `writes a copy into a directory to the file of the name of its source there, with the text of that source`(
        line: String
    ) {
        val names = written(line).map { it.file to it.source?.substringAfterLast('/') }

        assertThat(names).containsExactly("tools/src" to "src")
    }

    @Test
    fun `gives each source of a copy into a directory its own file, also for a directory named without a slash`() {
        val existing = FileWriters.written("cp a.sh lib/b.sh tools".split(' ')) { it == "tools" }

        assertThat(written("cp -t tools a.sh lib/b.sh") + existing).containsExactly(
            Write("tools/a.sh", "a.sh"),
            Write("tools/b.sh", "lib/b.sh"),
            Write("tools/a.sh", "a.sh"),
            Write("tools/b.sh", "lib/b.sh")
        )
    }

    @Test
    fun `copies onto the last operand with -T, and reads -t of rsync as the option that keeps the times`() {
        val plain = listOf("cp -T src tools", "mv --no-target-directory src tools", "install -T src tools")

        assertThat(plain.flatMap { FileWriters.written(it.split(' ')) { true } }).containsOnly(Write("tools", "src"))
        assertThat(written("rsync -t src run.sh")).containsExactly(Write("run.sh", "src"))
    }

    @Test
    fun `reads a group of short options up to a letter with a value, so that -ST gives -S the value T and is no -T`() {
        val written = FileWriters.written("cp -ST src tools".split(' ')) { it == "tools" }

        assertThat(written).containsExactly(Write("tools/src", "src"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["cp -R src/. dst", "cp -a src/. dst/", "rsync -a src/ dst", "ditto src dst", "cp -t dst src/."]
    )
    fun `writes a copy of the entries of a directory to the file of the name of each entry in the destination`(
        line: String
    ) {
        val entries = { name: String -> if (name.startsWith("src")) listOf("a.sh", ".git") else emptyList() }
        val written = FileWriters.written(line.split(' '), entries)

        assertThat(written.filter { it.file != "dst" }.map { it.file to it.source?.replace("/./", "/") })
            .containsExactlyInAnyOrder("dst/a.sh" to "src/a.sh", "dst/.git" to "src/.git")
    }

    @Test
    fun `gives a copy of a directory with a slash both its own file and its entries, whose text depends on the cp`() {
        val written = FileWriters.written("cp -R src/ dst".split(' '), { listOf("a.sh") }) { it == "dst" }

        assertThat(written).containsExactly(Write("dst/src", "src/"), Write("dst/a.sh", "src/a.sh", partial = true))
    }

    @Test
    fun `copies a directory itself without a slash or a dot, and lists entries only for cp, rsync, and ditto`() {
        val lines = listOf("cp -R src dst", "rsync -a src dst", "mv src/. dst", "install src/. dst")

        assertThat(lines.flatMap { FileWriters.written(it.split(' '), { listOf("a.sh") }) }.map { it.file })
            .containsOnly("dst")
    }

    @Test
    fun `reads the value of an option of cp, mv, or install as no operand`() {
        val lines = listOf("install -m 755 src run.sh", "cp -S .orig src run.sh", "mv --suffix .orig src run.sh")

        assertThat(lines.flatMap(::written)).containsOnly(Write("run.sh", "src"))
    }

    @Test
    fun `reads an operand with a brace list as written`() {
        assertThat(written("cp a.txt{,.bak}")).containsExactly(Write("a.txt{,.bak}", null))
    }

    @ParameterizedTest
    @CsvSource(
        "cat .git/config, true",
        "sed -n 1p .git/config, true",
        "sed -i s/a/b/ .git/config, false",
        "awk /url/ .git/config, true",
        "gawk -i inplace 1 .git/config, false",
        "sort .git/config, true",
        "cd .git, true",
        "cp a b, false",
        "find . -delete, false"
    )
    fun `counts a command of the reader table as a reader only without an in-place option`(
        line: String,
        reads: Boolean
    ) {
        val words = line.split(' ')

        assertThat(FileReaders.reads(words.first(), words.drop(1))).isEqualTo(reads)
    }

    @Test
    fun `gives the target of a copy from several sources, and of a link, a text that the parser does not read`() {
        assertThat(written("cp a b run.sh") + written("ln -s src run.sh")).containsExactly(
            Write("run.sh", null),
            Write("run.sh", null)
        )
    }

    @Test
    fun `gives the file of of= of dd the text of if= or of the standard input, and keeps the rest with notrunc`() {
        assertThat(written("dd if=src of=run.sh bs=1")).containsExactly(Write("run.sh", "src"))
        assertThat(written("dd of=run.sh")).containsExactly(Write("run.sh", "-"))
        assertThat(written("dd if=src of=run.sh conv=notrunc")).containsExactly(Write("run.sh", "src", partial = true))
        assertThat(written("dd if=src")).isEmpty()
    }

    @Test
    fun `gives each operand of tee the standard input, which -a appends`() {
        assertThat(written("tee a b")).containsExactly(Write("a", "-"), Write("b", "-"))
        assertThat(written("tee -a a") + written("tee --append a")).containsOnly(Write("a", "-", partial = true))
    }

    @ParameterizedTest
    @ValueSource(strings = ["sed -i s/a/b/ run.sh", "gsed -i -f edit.sed run.sh", "perl -pi -e s/a/b/ run.sh"])
    fun `gives each file of an in-place edit a text that the parser does not read`(line: String) {
        assertThat(written(line)).containsExactly(Write("run.sh", null))
        assertThat(FileWriters.changesOperands(command(line))).isTrue()
    }

    @Test
    fun `counts sed and perl as writers of their operands only with an in-place option`() {
        val commands = listOf("sed -n /x/p run.sh", "perl -ne print run.sh").map(::command)

        assertThat(commands.map(FileWriters::changesOperands)).containsOnly(false)
        assertThat(written("sed -n /x/p run.sh")).isEmpty()
    }

    @Test
    fun `counts a removal and a link as changes of their operands, and gives the link a text that it does not read`() {
        val commands = listOf("rm -f run.sh", "ln -s src run.sh").map(::command)

        assertThat(commands.map(FileWriters::changesOperands)).containsOnly(true)
        assertThat(written("rm -f run.sh")).isEmpty()
        assertThat(written("ln -s src run.sh")).containsExactly(Write("run.sh", null))
    }

    @Test
    fun `gives each operand of a truncation a text that the parser does not read`() {
        assertThat(written("truncate --size=0 a b"))
            .containsExactly(Write("a", null, partial = true), Write("b", null, partial = true))
    }

    @Test
    fun `counts a removal and a move as removals of a directory with all that it holds, and a truncation not`() {
        val removals = listOf("rm -rf d", "rmdir d", "mv d e", "unlink d", "shred d").map(::command)
        val others = listOf("truncate -s 0 d", "cp -r d e", "ln -s d e", "tee d").map(::command)

        assertThat(removals.map(FileWriters::removed)).containsOnly(listOf("d"))
        assertThat(others.map(FileWriters::removed)).containsOnly(emptyList())
        assertThat(FileWriters.removed(command("mv d f e"))).containsExactly("d", "f")
        assertThat(FileWriters.changesOperands(command("truncate -s 0 d"))).isTrue()
    }
}
