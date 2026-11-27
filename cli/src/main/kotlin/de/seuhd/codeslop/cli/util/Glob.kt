package de.seuhd.codeslop.cli.util

/**
 * A glob over paths relative to the root of a repository, with `/` as the separator: `**` matches any number of
 * directories, `*` any characters except `/`, and `?` one such character. A glob without `/` matches the name of a
 * file in any directory.
 */
class Glob(
    private val pattern: String
) {
    private val regex: Regex = Regex(toRegex(if ('/' in pattern) pattern else "**/$pattern"))

    fun matches(path: String): Boolean = regex.matches(path)

    private fun toRegex(glob: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < glob.length) {
            when {
                glob.startsWith("**/", i) -> {
                    out.append("(?:.*/)?")
                    i += "**/".length
                }

                glob.startsWith("**", i) -> {
                    out.append(".*")
                    i += "**".length
                }

                else -> {
                    out.append(
                        when (val c = glob[i]) {
                            '*' -> "[^/]*"
                            '?' -> "[^/]"
                            else -> Regex.escape(c.toString())
                        }
                    )
                    i++
                }
            }
        }
        return out.toString()
    }

    override fun toString(): String = pattern
}
