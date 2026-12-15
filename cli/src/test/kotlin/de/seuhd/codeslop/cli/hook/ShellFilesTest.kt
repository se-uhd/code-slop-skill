package de.seuhd.codeslop.cli.hook

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The files that a shell line reads, from the line itself or from the file system. */
class ShellFilesTest {
    @Test
    fun `gives the text that the line writes into a file, and none for a file that the line writes twice`() {
        val files = ShellFiles({ "#!/bin/sh\nls\n" })
        files.write("tool", append = false) { "#!/bin/sh\ngh pr view\n" }
        files.write("twice", append = false) { "#!/bin/sh\n" }
        files.write("twice", append = true) { "git push\n" }

        assertThat(listOf(files.read("tool"), files.read("twice"), files.read("other")))
            .containsExactly("#!/bin/sh\ngh pr view\n", null, "#!/bin/sh\nls\n")
    }
}
